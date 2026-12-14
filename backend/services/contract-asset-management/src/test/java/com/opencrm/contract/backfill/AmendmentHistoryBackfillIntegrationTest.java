package com.opencrm.contract.backfill;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 20 W20.3 DRG-566 PostgreSQL 16 integration proof:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} cleanly validates with zero entity edits against {@code V1_37}</li>
 *   <li>{@code STANDARD} row with {@code NULL lifecycle_change_id} is rejected with SQLSTATE {@code 23514}</li>
 *   <li>Dry-run performs 0 writes; apply is 100% idempotent (2 -> 0); {@code contracts.last_executed_seq} stays 0;
 *       0 rows added to {@code amendment_document_lines}, {@code amendment_document_revisions},
 *       {@code amendment_document_events}, {@code outbox_events}, or {@code audit_entries}</li>
 *   <li>Marker-scoped compensate deletes ONLY {@code V1_37_HISTORY_BACKFILL} rows leaving {@code V1_8_HEADER_BACKFILL}
 *       contracts 100% intact</li>
 *   <li>{@code V1_37} migrate -> manual non-CASCADE rollback -> re-migrate on an isolated database</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"
})
@DisplayName("Wave 20 W20.3 DRG-566 PostgreSQL 16 legacy history backfill, CHECK guard, compensation, and V1_37 rollback IT")
class AmendmentHistoryBackfillIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AmendmentHistoryBackfillService backfillService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    @Test
    @DisplayName("STANDARD document with NULL lifecycle_change_id is rejected by chk_amendment_documents_standard_required_fields (SQLSTATE 23514)")
    void standardDocumentNullLifecycleChangeRejected() {
        UUID tenantId = UUID.randomUUID();
        UUID contractId = insertContract(tenantId, "C-STD-" + UUID.randomUUID().toString().substring(0, 8));

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO amendment_documents (
                    tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision,
                    intent, initiation_trigger, provisional_number, document_kind, status,
                    current_revision_no, signature_policy, action_date, contract_effective_date,
                    currency_code, evidence_class, created_by
                ) VALUES (
                    ?, ?, NULL, NULL,
                    'AMEND', 'MANUAL', 'PROV-STD-1', 'AMENDMENT', 'DRAFT',
                    NULL, 'NOT_REQUIRED', DATE '2026-12-01', DATE '2026-12-01',
                    'USD', 'STANDARD', 'test-actor'
                )
                """, tenantId, contractId))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("23514"));
    }

    @Test
    @DisplayName("Dry-run (0 writes), 2x idempotent apply (last_executed_seq=0, 0 lines/events/outbox/audit), and marker-scoped compensate leaving V1_8 intact")
    void dryRunApplyIdempotentCompensatePreservesV18AndZeroSideEffects() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        String subUuid = UUID.randomUUID().toString();
        String acceptedQuoteId = "Q-LEGACY-" + UUID.randomUUID().toString().substring(0, 8);

        // Seed subscription and run V1_8 contract_header_backfill_apply to create a V1_8_HEADER_BACKFILL contract
        Long subId = jdbcTemplate.queryForObject("""
                INSERT INTO subscriptions (
                    uuid, subscription_number, customer_id, quote_id, status, plan_name,
                    start_date, end_date, currency_code, created_by
                ) VALUES (
                    ?, ?, ?, ?, 'ACTIVE', 'Enterprise Plan',
                    DATE '2026-01-01', DATE '2026-12-31', 'EUR', 'test-seed'
                ) RETURNING id
                """, Long.class, subUuid, "SUB-" + subUuid.substring(0, 8), customerId.toString(), acceptedQuoteId);

        Long headersLinked = jdbcTemplate.queryForObject(
                "SELECT contract_header_backfill_apply(?)", Long.class, tenantId);
        assertThat(headersLinked).isEqualTo(1L);

        UUID contractId = jdbcTemplate.queryForObject(
                "SELECT contract_id FROM subscriptions WHERE id = ?", UUID.class, subId);
        assertThat(contractId).isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT created_by FROM contracts WHERE id = ?", String.class, contractId))
                .isEqualTo("V1_8_HEADER_BACKFILL");

        jdbcTemplate.update("""
                INSERT INTO applied_quote_acceptances (
                    uuid, accepted_quote_id, subscription_id, operation, commercial_digest, created_by
                ) VALUES (?, ?, ?, 'RENEW', ?, 'test-seed')
                """, UUID.randomUUID().toString(), acceptedQuoteId, subId, "a".repeat(64));

        // Verify REVOKE ALL FROM PUBLIC on all 4 V1_37 SQL functions
        for (String fn : List.of(
                "amendment_history_backfill_dry_run(uuid)",
                "amendment_history_backfill_count(uuid)",
                "amendment_history_backfill_apply(uuid)",
                "amendment_history_backfill_compensate(uuid)")) {
            Boolean publicExec = jdbcTemplate.queryForObject(
                    "SELECT has_function_privilege('public', ?, 'EXECUTE')", Boolean.class, fn);
            assertThat(publicExec).as("PUBLIC execute must be revoked on " + fn).isFalse();
        }

        // Snapshot side-effect table counts (never DELETE FROM audit_entries!)
        long linesBefore = countTable("amendment_document_lines");
        long revisionsBefore = countTable("amendment_document_revisions");
        long eventsBefore = countTable("amendment_document_events");
        long outboxBefore = countTable("outbox_events");
        long auditBefore = countTable("audit_entries");

        String adminToken = TestTokens.user("admin-566", "Admin").tenant(tenantId.toString()).bearer();

        // 1. Dry-run returns (1 original, 1 backfilled, 2 total) with 0 writes
        mockMvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.originalCandidates").value(1))
                .andExpect(jsonPath("$.data.backfilledCandidates").value(1))
                .andExpect(jsonPath("$.data.totalCandidates").value(2))
                .andExpect(jsonPath("$.data.writesPerformed").value(false))
                .andExpect(jsonPath("$.data.marker").value("V1_37_HISTORY_BACKFILL"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM amendment_documents WHERE tenant_id = ?", Long.class, tenantId)).isZero();

        // 2. Apply without dryRunConfirmed=true fails closed 422
        mockMvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":false}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("DRY_RUN_CONFIRMATION_REQUIRED"));

        // 3. Apply 1st run inserts 2 rows (1 ORIGINAL seq 0 + 1 BACKFILLED request_identifier=accepted_quote_id)
        mockMvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.insertedCount").value(2))
                .andExpect(jsonPath("$.data.idempotentNoOp").value(false))
                .andExpect(jsonPath("$.data.marker").value("V1_37_HISTORY_BACKFILL"));

        Map<String, Object> origRow = jdbcTemplate.queryForMap(
                "SELECT document_kind, evidence_class, status, amendment_seq, amendment_number, "
                        + "lifecycle_change_id, current_revision_no, tcv_delta, currency_code, created_by "
                        + "FROM amendment_documents WHERE contract_id = ? AND document_kind = 'ORIGINAL'",
                contractId);
        assertThat(origRow.get("evidence_class")).isEqualTo("LEGACY");
        assertThat(origRow.get("status")).isEqualTo("APPLIED");
        assertThat(origRow.get("amendment_seq")).isEqualTo(0);
        assertThat((String) origRow.get("amendment_number")).endsWith("-0");
        assertThat(origRow.get("lifecycle_change_id")).isNull();
        assertThat(origRow.get("current_revision_no")).isNull();
        assertThat(origRow.get("tcv_delta")).isNull();
        assertThat(origRow.get("currency_code")).isEqualTo("EUR");
        assertThat(origRow.get("created_by")).isEqualTo("V1_37_HISTORY_BACKFILL");

        Map<String, Object> bfRow = jdbcTemplate.queryForMap(
                "SELECT document_kind, evidence_class, status, request_identifier, amendment_seq, amendment_number, "
                        + "lifecycle_change_id, current_revision_no, tcv_delta, currency_code, created_by "
                        + "FROM amendment_documents WHERE contract_id = ? AND document_kind = 'BACKFILLED'",
                contractId);
        assertThat(bfRow.get("evidence_class")).isEqualTo("LEGACY");
        assertThat(bfRow.get("status")).isEqualTo("APPLIED");
        assertThat(bfRow.get("request_identifier")).isEqualTo(acceptedQuoteId);
        assertThat(bfRow.get("amendment_seq")).isNull();
        assertThat(bfRow.get("amendment_number")).isNull();
        assertThat(bfRow.get("lifecycle_change_id")).isNull();
        assertThat(bfRow.get("current_revision_no")).isNull();
        assertThat(bfRow.get("tcv_delta")).isNull();
        assertThat(bfRow.get("currency_code")).isEqualTo("EUR");
        assertThat(bfRow.get("created_by")).isEqualTo("V1_37_HISTORY_BACKFILL");

        // contracts.last_executed_seq MUST remain 0; ZERO side-effect rows in lines/revisions/events/outbox/audit
        Integer lastExecSeq = jdbcTemplate.queryForObject(
                "SELECT last_executed_seq FROM contracts WHERE id = ?", Integer.class, contractId);
        assertThat(lastExecSeq).isZero();
        assertThat(countTable("amendment_document_lines")).isEqualTo(linesBefore);
        assertThat(countTable("amendment_document_revisions")).isEqualTo(revisionsBefore);
        assertThat(countTable("amendment_document_events")).isEqualTo(eventsBefore);
        assertThat(countTable("outbox_events")).isEqualTo(outboxBefore);
        assertThat(countTable("audit_entries")).isEqualTo(auditBefore);

        // 4. Apply 2nd run is 100% idempotent (0 rows inserted)
        mockMvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.insertedCount").value(0))
                .andExpect(jsonPath("$.data.idempotentNoOp").value(true));
        assertThat(backfillService.count(tenantId)).isZero();

        // 5. Marker-scoped compensate deletes ONLY V1_37_HISTORY_BACKFILL rows, leaving V1_8_HEADER_BACKFILL intact
        mockMvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/compensate")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.removedCount").value(2))
                .andExpect(jsonPath("$.data.marker").value("V1_37_HISTORY_BACKFILL"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM amendment_documents WHERE tenant_id = ?", Long.class, tenantId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM contracts WHERE id = ? AND created_by = 'V1_8_HEADER_BACKFILL'",
                Long.class, contractId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("Dry-run and apply backfill RENEW history while excluding NEW sales")
    void dryRunAndApplyExcludeNewSalesFromAmendmentHistory() {
        UUID tenantId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID contractId = insertContract(
                tenantId, "C-MIXED-" + UUID.randomUUID().toString().substring(0, 8));
        String subUuid = UUID.randomUUID().toString();
        String newQuoteId = "Q-NEW-" + UUID.randomUUID().toString().substring(0, 8);
        String renewalQuoteId = "Q-RENEW-" + UUID.randomUUID().toString().substring(0, 8);

        Long subId = jdbcTemplate.queryForObject("""
                INSERT INTO subscriptions (
                    uuid, subscription_number, customer_id, quote_id, status, plan_name,
                    start_date, end_date, currency_code, contract_id, created_by
                ) VALUES (
                    ?, ?, ?, ?, 'ACTIVE', 'Enterprise Plan',
                    DATE '2026-01-01', DATE '2026-12-31', 'EUR', ?, 'test-seed'
                ) RETURNING id
                """, Long.class, subUuid, "SUB-" + subUuid.substring(0, 8),
                customerId.toString(), newQuoteId, contractId);

        jdbcTemplate.update("""
                INSERT INTO applied_quote_acceptances (
                    uuid, accepted_quote_id, subscription_id, operation, commercial_digest, created_by
                ) VALUES
                    (?, ?, ?, 'NEW', ?, 'test-seed'),
                    (?, ?, ?, 'RENEW', ?, 'test-seed')
                """, UUID.randomUUID().toString(), newQuoteId, subId, "a".repeat(64),
                UUID.randomUUID().toString(), renewalQuoteId, subId, "b".repeat(64));

        var dryRun = backfillService.dryRun(tenantId);
        assertThat(dryRun.originalCandidates()).isEqualTo(1);
        assertThat(dryRun.backfilledCandidates()).isEqualTo(1);
        assertThat(dryRun.totalCandidates()).isEqualTo(2);
        assertThat(dryRun.writesPerformed()).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM amendment_documents WHERE tenant_id = ?", Long.class, tenantId)).isZero();

        var firstApply = backfillService.apply(tenantId, true);
        assertThat(firstApply.insertedCount()).isEqualTo(2);
        assertThat(firstApply.idempotentNoOp()).isFalse();

        assertThat(jdbcTemplate.queryForList("""
                SELECT request_identifier
                  FROM amendment_documents
                 WHERE tenant_id = ?
                   AND document_kind = 'BACKFILLED'
                """, String.class, tenantId))
                .containsExactly(renewalQuoteId);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*)
                  FROM amendment_documents
                 WHERE tenant_id = ?
                   AND request_identifier = ?
                """, Long.class, tenantId, newQuoteId)).isZero();

        assertThat(backfillService.count(tenantId)).isZero();
        var secondApply = backfillService.apply(tenantId, true);
        assertThat(secondApply.insertedCount()).isZero();
        assertThat(secondApply.idempotentNoOp()).isTrue();
    }

    @Test
    @DisplayName("V1_37 migrate -> manual non-CASCADE rollback -> re-migrate succeeds cleanly on an isolated DB")
    void v137MigrateRollbackAndRemigrate() throws Exception {
        String isolatedDb = "v137_rollback_test";
        try (Connection adminConn = POSTGRES.createConnection("");
             Statement st = adminConn.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + isolatedDb);
            st.execute("CREATE DATABASE " + isolatedDb);
        }

        String isolatedUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + isolatedDb);
        DriverManagerDataSource ds = new DriverManagerDataSource(
                isolatedUrl, POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway flyway = Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .target("1.37")
                .load();
        flyway.migrate();

        JdbcTemplate isolatedJdbc = new JdbcTemplate(ds);
        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.37' AND success = true",
                Integer.class)).isEqualTo(1);

        Path rollbackPath = resolveRollbackScript();
        String rollbackSql = Files.readString(rollbackPath);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        // Confirm version 1.37 removed, 4 functions dropped, and lifecycle_change_id NOT NULL restored
        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.37'", Integer.class)).isZero();
        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM pg_proc WHERE proname LIKE 'amendment_history_backfill_%'",
                Integer.class)).isZero();
        assertThat(isolatedJdbc.queryForObject(
                "SELECT is_nullable FROM information_schema.columns "
                        + "WHERE table_name = 'amendment_documents' AND column_name = 'lifecycle_change_id'",
                String.class)).isEqualTo("NO");

        // Re-migrate cleanly and verify V1_37 restored
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("1.37").load().migrate();
        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.37' AND success = true",
                Integer.class)).isEqualTo(1);
        assertThat(isolatedJdbc.queryForObject(
                "SELECT amendment_history_backfill_count(?)", Long.class, UUID.randomUUID())).isZero();
    }

    private UUID insertContract(UUID tenantId, String contractNumber) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO contracts (
                    tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by
                ) VALUES (
                    ?, ?, ?, 'TERMED',
                    DATE '2026-01-01', DATE '2026-12-31', 'ACTIVE', 0, 'test-actor'
                ) RETURNING id
                """, UUID.class, tenantId, contractNumber, UUID.randomUUID());
    }

    private long countTable(String table) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return count == null ? 0L : count;
    }

    private static String findSqlState(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static Path resolveRollbackScript() {
        Path fromModule = Path.of("src/main/resources/db/rollback/V1_37__revert_legacy_history_backfill_schema.sql");
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        Path fromRoot = Path.of(
                "backend/services/contract-asset-management/src/main/resources/db/rollback/V1_37__revert_legacy_history_backfill_schema.sql");
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("V1_37 rollback script not found from " + Path.of("").toAbsolutePath());
    }
}
