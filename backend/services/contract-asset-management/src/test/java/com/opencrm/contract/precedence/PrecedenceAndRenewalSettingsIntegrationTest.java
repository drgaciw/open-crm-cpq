package com.opencrm.contract.precedence;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentRevision;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.AmendmentMode;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.EvidenceClass;
import com.opencrm.contract.domain.documents.InitiationTrigger;
import com.opencrm.contract.domain.documents.RevisionCloseStatus;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRevisionRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 17 W17.1 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1_1..V1_34}</li>
 *   <li>DRG-592 {@code NEW_CONTRACT} precedence transfer, original staying {@code ACTIVE} + {@code precedence_flag=false},
 *       successor {@code ACTIVE} + {@code precedence_flag=true} + {@code prior_contract_id}, subscription retargeting,
 *       and BC-20 {@link AuditTrailService#verifyChainIntegrity()} intact (never deleting from {@code audit_entries})</li>
 *   <li>DRG-596 safe OFF defaults, settings upsert + append-only {@code contract_renewal_settings_audit} SQLSTATE 42501
 *       trigger refusing UPDATE/DELETE, and all 4 kickoff eligibility outcomes</li>
 *   <li>Flyway {@code V1_34} migrate -> manual non-CASCADE rollback -> re-migrate on an isolated DB</li>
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
@DisplayName("Wave 17 W17.1 PostgreSQL 16 DRG-592 precedence, DRG-596 renewal settings & audit trigger, and V1_34 rollback IT")
class PrecedenceAndRenewalSettingsIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    @Autowired WebApplicationContext context;
    @Autowired ContractHeaderRepository contracts;
    @Autowired AmendmentDocumentRepository amendments;
    @Autowired AmendmentDocumentRevisionRepository revisions;
    @Autowired AuditTrailService auditTrailService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("DRG-592 NEW_CONTRACT transfer retargets subscriptions, keeps original ACTIVE, and preserves BC-20 audit chain")
    void drg592NewContractPrecedenceTransferAndBc20AuditChain() throws Exception {
        ContractHeader original = seedContract(TENANT_A, "C-592-ORIG-" + UUID.randomUUID().toString().substring(0, 6));
        AmendmentDocument executedNewContract = seedAmendment(
                TENANT_A, original.getId(), AmendmentMode.NEW_CONTRACT, AmendmentDocumentStatus.EXECUTED);

        // Seed a subscription attached to original contract_id
        String subNum = "SUB-592-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO subscriptions (uuid, subscription_number, tenant_id, customer_id, customer_account_id,
                    quote_id, contract_id, status, plan_name, start_date, end_date, currency_code,
                    erp_sync_status, commercial_revision, version, is_deleted, created_at)
                VALUES (?, ?, ?, 'CUST-592', ?, 'Q-592', ?, 'ACTIVE', 'Enterprise', DATE '2026-01-01',
                    DATE '2026-12-31', 'USD', 'PENDING', 1, 0, false, now())
                """, UUID.randomUUID().toString(), subNum, TENANT_A, original.getCustomerAccountId(), original.getId());

        long auditBefore = countAuditEntries();

        String admin = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String rep = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String successorNum = "C-592-SUCC-" + UUID.randomUUID().toString().substring(0, 6);

        MvcResult transferRes = mvc.perform(post("/api/v1/contracts/" + original.getId() + "/precedence/transfer")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amendmentDocumentId": "%s",
                                  "successorContractNumber": "%s",
                                  "reason": "DRG-592 IT new contract precedence"
                                }
                                """.formatted(executedNewContract.getId(), successorNum)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.originalContractStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.originalPrecedenceFlag").value(false))
                .andExpect(jsonPath("$.data.successorContractNumber").value(successorNum))
                .andExpect(jsonPath("$.data.successorContractStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.successorPrecedenceFlag").value(true))
                .andExpect(jsonPath("$.data.successorPriorContractId").value(original.getId().toString()))
                .andExpect(jsonPath("$.data.retargetedSubscriptionsCount").value(1))
                .andReturn();

        UUID successorId = UUID.fromString(
                JsonPath.read(transferRes.getResponse().getContentAsString(), "$.data.successorContractId"));

        // Verify subscription was retargeted to successor contract
        UUID retargetedContractId = jdbc.queryForObject(
                "SELECT contract_id FROM subscriptions WHERE subscription_number = ?",
                UUID.class, subNum);
        assertThat(retargetedContractId).isEqualTo(successorId);

        // Verify original remains ACTIVE with precedence_flag=false
        ContractHeader reloadedOriginal = contracts.findByIdAndTenantId(original.getId(), TENANT_A).orElseThrow();
        assertThat(reloadedOriginal.getStatus()).isEqualTo(ContractStatus.ACTIVE);
        assertThat(reloadedOriginal.isPrecedenceFlag()).isFalse();

        // Commercial GET reads full 2-contract chain
        mvc.perform(get("/api/v1/contracts/" + successorId + "/precedence")
                        .header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.precedenceFlag").value(true))
                .andExpect(jsonPath("$.data.chain.length()").value(2));

        // BC-20 AuditTrailService delta count (+2: PRECEDENCE_ESTABLISHED + PRECEDENCE_TRANSFERRED) & intact chain
        long auditAfter = countAuditEntries();
        assertThat(auditAfter - auditBefore).isEqualTo(2L);
        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).isTrue();
    }

    @Test
    @DisplayName("DRG-596 defaults OFF, upsert + append-only SQLSTATE 42501 trigger, and all 4 kickoff eligibility outcomes")
    void drg596RenewalSettingsAuditTriggerAndKickoffMatrix() throws Exception {
        ContractHeader contract = seedContract(TENANT_A, "C-596-" + UUID.randomUUID().toString().substring(0, 6));
        String admin = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String rep = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String base = "/api/v1/contracts/" + contract.getId() + "/renewal-settings";

        // 1. Default GET returns safe OFF defaults without writing a row
        mvc.perform(get(base).header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoRenewEnabled").value(false))
                .andExpect(jsonPath("$.data.autoKickoffEnabled").value(false))
                .andExpect(jsonPath("$.data.autoKickoffLeadDays").value(90))
                .andExpect(jsonPath("$.data.persisted").value(false));

        // 2. Kickoff eligibility #1: OPT_IN_DISABLED
        mvc.perform(post(base + "/kickoff-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"renewalDate":"2026-12-31","asOfDate":"2026-11-15","hasOpenRenewalDraft":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.status").value("OPT_IN_DISABLED"));

        // 3. Admin upserts opt-in settings (autoKickoffEnabled=true, leadDays=90, noticePeriodDays=45)
        mvc.perform(put(base)
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"autoRenewEnabled":false,"autoKickoffEnabled":true,"autoKickoffLeadDays":90,"noticePeriodDays":45,"reason":"Opt-in approved"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoKickoffEnabled").value(true))
                .andExpect(jsonPath("$.data.noticePeriodDays").value(45))
                .andExpect(jsonPath("$.data.persisted").value(true));

        // 4. Kickoff eligibility #2: OUTSIDE_LEAD_WINDOW
        mvc.perform(post(base + "/kickoff-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"renewalDate":"2026-12-31","asOfDate":"2026-08-01","hasOpenRenewalDraft":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.status").value("OUTSIDE_LEAD_WINDOW"));

        // 5. Kickoff eligibility #3: DUPLICATE_OPEN_RENEWAL_NOOP
        mvc.perform(post(base + "/kickoff-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"renewalDate":"2026-12-31","asOfDate":"2026-11-15","hasOpenRenewalDraft":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.status").value("DUPLICATE_OPEN_RENEWAL_NOOP"));

        // 6. Kickoff eligibility #4: ELIGIBLE_FOR_DRAFT
        mvc.perform(post(base + "/kickoff-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"renewalDate":"2026-12-31","asOfDate":"2026-11-15","hasOpenRenewalDraft":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.status").value("ELIGIBLE_FOR_DRAFT"));

        // 7. Audit trail has 1 row and PostgreSQL trigger refuses UPDATE and DELETE with SQLSTATE 42501
        mvc.perform(get(base + "/audit").header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].eventType").value("SETTINGS_CREATED"));

        assertSqlState42501(() -> jdbc.update(
                "UPDATE contract_renewal_settings_audit SET reason = 'tampered' WHERE contract_id = ?",
                contract.getId()));
        assertSqlState42501(() -> jdbc.update(
                "DELETE FROM contract_renewal_settings_audit WHERE contract_id = ?",
                contract.getId()));
    }

    @Test
    @DisplayName("Flyway V1_34 migrates cleanly, manual non-CASCADE rollback removes version 1.34, and re-migrates cleanly")
    void flywayV134MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v134_rollback_it");
            stmt.execute("CREATE DATABASE cam_v134_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v134_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_34
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.34")
                .load()
                .migrate();

        assertThat(columnExists(rollbackJdbc, "amendment_documents", "amendment_mode")).isTrue();
        assertThat(columnExists(rollbackJdbc, "contracts", "precedence_flag")).isTrue();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings")).isTrue();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings_audit")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.34")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.33")).isEqualTo(1);

        // 2. Execute manual V1_34 non-CASCADE rollback
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_34__revert_amendment_modes_and_renewal_settings.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(columnExists(rollbackJdbc, "amendment_documents", "amendment_mode")).isFalse();
        assertThat(columnExists(rollbackJdbc, "contracts", "precedence_flag")).isFalse();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings")).isFalse();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings_audit")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.34")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.33")).isEqualTo(1);

        // 3. Re-migrate V1_34 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.34")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(columnExists(rollbackJdbc, "amendment_documents", "amendment_mode")).isTrue();
        assertThat(columnExists(rollbackJdbc, "contracts", "precedence_flag")).isTrue();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings")).isTrue();
        assertThat(tableExists(rollbackJdbc, "contract_renewal_settings_audit")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.34")).isEqualTo(1);
    }

    private ContractHeader seedContract(UUID tenantId, String number) {
        return new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(ContractHeader.builder()
                .tenantId(tenantId)
                .contractNumber(number)
                .customerAccountId(UUID.randomUUID())
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .precedenceFlag(false)
                .createdBy("it-seed")
                .build()));
    }

    private AmendmentDocument seedAmendment(UUID tenantId, UUID contractId,
                                            AmendmentMode mode, AmendmentDocumentStatus status) {
        return new TransactionTemplate(transactions).execute(_ -> {
            UUID docId = UUID.randomUUID();
            Instant now = Instant.now();
            AmendmentDocument doc = amendments.saveAndFlush(AmendmentDocument.builder()
                    .id(docId)
                    .tenantId(tenantId)
                    .contractId(contractId)
                    .lifecycleChangeId(UUID.randomUUID())
                    .lifecycleChangeRevision(1)
                    .intent(AmendmentIntent.RESTRUCTURE)
                    .initiationTrigger(InitiationTrigger.MANUAL)
                    .provisionalNumber("PROV-" + UUID.randomUUID().toString().substring(0, 8))
                    .amendmentSeq(status == AmendmentDocumentStatus.EXECUTED ? 1 : null)
                    .amendmentNumber(status == AmendmentDocumentStatus.EXECUTED
                            ? "AMD-" + UUID.randomUUID().toString().substring(0, 6) : null)
                    .documentKind(DocumentKind.AMENDMENT)
                    .amendmentMode(mode)
                    .status(status)
                    .currentRevisionNo(1)
                    .executedRevisionNo(status == AmendmentDocumentStatus.EXECUTED ? 1 : null)
                    .signaturePolicy(SignaturePolicy.NOT_REQUIRED)
                    .actionDate(LocalDate.of(2026, 6, 15))
                    .contractEffectiveDate(LocalDate.of(2026, 6, 15))
                    .currencyCode("USD")
                    .tcvDelta(BigDecimal.ZERO)
                    .arrDelta(BigDecimal.ZERO)
                    .oneTimeTotal(BigDecimal.ZERO)
                    .creditTotal(BigDecimal.ZERO)
                    .contentDigest("a".repeat(64))
                    .evidenceClass(EvidenceClass.STANDARD)
                    .executedAt(status == AmendmentDocumentStatus.EXECUTED ? now : null)
                    .createdBy("it-seed")
                    .build());
            revisions.saveAndFlush(AmendmentDocumentRevision.builder()
                    .documentId(docId)
                    .revisionNo(1)
                    .tenantId(tenantId)
                    .lifecycleChangeRevision(1)
                    .targetQuoteId(UUID.randomUUID())
                    .contentDigest("a".repeat(64))
                    .inputsSnapshotRef("snapshot://it-seed/" + docId)
                    .statusAtClose(status == AmendmentDocumentStatus.EXECUTED
                            ? RevisionCloseStatus.EXECUTED : RevisionCloseStatus.OPEN)
                    .frozenAt(status == AmendmentDocumentStatus.EXECUTED ? now : null)
                    .createdBy("it-seed")
                    .build());
            return doc;
        });
    }

    private long countAuditEntries() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM audit_entries", Long.class);
        return count == null ? 0L : count;
    }

    private static void assertSqlState42501(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("42501"));
    }

    private static String findSqlState(Throwable ex) {
        Throwable curr = ex;
        while (curr != null) {
            if (curr instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
            curr = curr.getCause();
        }
        return null;
    }

    private static boolean columnExists(JdbcTemplate jdbc, String table, String column) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'contract' AND table_name = ? AND column_name = ?
                )
                """, Boolean.class, table, column);
        return Boolean.TRUE.equals(exists);
    }

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'contract' AND table_name = ?
                )
                """, Boolean.class, table);
        return Boolean.TRUE.equals(exists);
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }
}
