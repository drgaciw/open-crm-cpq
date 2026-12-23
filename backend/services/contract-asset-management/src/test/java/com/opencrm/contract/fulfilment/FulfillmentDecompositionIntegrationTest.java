package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentRequest;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeUnitInput;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.FulfillmentRequestView;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-578 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against {@code V1_39__create_fulfilment_requests.sql}</li>
 *   <li>Full {@code (LicenseModel, ActionCode)} persistence, idempotent replay, {@code BLOCKED}
 *       preservation of committed units, and cross-tenant 404 isolation</li>
 *   <li>DB CHECK constraint {@code chk_fulfilment_requests_non_compensatable} rejecting
 *       {@code REVOKE}/{@code REGENERATE} with {@code compensatable=true} (SQLSTATE 23514)</li>
 *   <li>Flyway {@code V1_39} migrate -> manual non-cascading rollback ({@code version='1.39'} removed) ->
 *       re-migrate pinned with {@code .target("1.39")}</li>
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
@DisplayName("DRG-578 PostgreSQL 16 fulfilment_requests persistence, DB CHECK, and V1_39 rollback IT")
class FulfillmentDecompositionIntegrationTest {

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
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final LocalDate EFF = LocalDate.of(2026, 7, 1);
    private static final LocalDate ENT_END = LocalDate.of(2026, 9, 30);

    @Autowired ContractHeaderRepository contracts;
    @Autowired FulfillmentDecompositionService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    @DisplayName("persists decomposition idempotently, preserves committed units alongside BLOCKED, enforces SQLSTATE 23514 non-compensatable CHECK, and enforces cross-tenant 404")
    void persistenceIdempotencyCheckConstraintAndCrossTenantIsolation() {
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-578-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("w23-it")
                        .build()));

        UUID docId = seedAmendmentDocument(TENANT_A, contract.getId());

        DecomposeFulfillmentRequest req = new DecomposeFulfillmentRequest(docId, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true),
                new DecomposeUnitInput(2, LicenseModel.TERM_LICENSE, ActionCode.RENEW, null, null, EFF, null, true),
                new DecomposeUnitInput(3, LicenseModel.SUBSCRIPTION, ActionCode.RENEW, null, null, EFF, null, true),
                new DecomposeUnitInput(4, LicenseModel.PERPETUAL, ActionCode.UPGRADE, null, null, EFF, ENT_END, true),
                new DecomposeUnitInput(5, LicenseModel.PERPETUAL, ActionCode.ADD, null, null, EFF, null, false)));

        DecomposeFulfillmentResponse first = service.decomposeAndPersist(TENANT_A, "rep-578", req);
        assertThat(first.erpSyncDispatched()).isFalse();
        assertThat(first.orderServiceCalled()).isFalse();
        // Unit 1 (PROVISION), Unit 2 (REGENERATE), Unit 4 (PROVISION + REVOKE), Unit 5 (BLOCKED) = 5 persisted rows
        assertThat(first.persistedRequests()).hasSize(5);
        // Unit 3 (SUBSCRIPTION RENEW -> EXTEND reserved noOp) = 1 noOp
        assertThat(first.noOpUnits()).hasSize(1);
        assertThat(first.noOpUnits().getFirst().reservedOperation()).isEqualTo("EXTEND");
        assertThat(first.blockedCount()).isEqualTo(1);

        // Idempotent replay returns exact same persisted IDs and zero duplicate rows
        DecomposeFulfillmentResponse replay = service.decomposeAndPersist(TENANT_A, "rep-578", req);
        assertThat(replay.persistedRequests().stream().map(fulfillmentRequestView -> fulfillmentRequestView.id()).toList())
                .containsExactlyElementsOf(first.persistedRequests().stream().map(fulfillmentRequestView -> fulfillmentRequestView.id()).toList());
        Long rowCount = jdbc.queryForObject(
                "SELECT count(*) FROM fulfilment_requests WHERE tenant_id = ? AND document_id = ?",
                Long.class, TENANT_A, docId);
        assertThat(rowCount).isEqualTo(5L);

        // Verify listByDocument returns deterministic order with non-compensatable invariants
        List<FulfillmentRequestView> listed = service.listByDocument(TENANT_A, docId);
        assertThat(listed).hasSize(5);
        assertThat(listed.stream().filter(r -> r.operation() == FulfillmentOperation.REVOKE
                || r.operation() == FulfillmentOperation.REGENERATE))
                .allMatch(r -> !r.compensatable());
        assertThat(listed.stream().filter(r -> r.status() == FulfillmentRequestStatus.BLOCKED))
                .singleElement()
                .satisfies(r -> assertThat(r.blockingReason())
                        .isEqualTo(FulfillmentDecompositionEngine.UNMAPPED_ON_PREM_UNIT));

        // Cross-tenant 404 isolation
        assertThatThrownBy(() -> service.listByDocument(TENANT_B, docId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_B, "rep-other", req))
                .isInstanceOf(ResourceNotFoundException.class);

        // DB CHECK constraint chk_fulfilment_requests_non_compensatable rejects REVOKE & REGENERATE with compensatable=true (SQLSTATE 23514)
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO fulfilment_requests (
                    id, tenant_id, document_id, unit_no, operation, license_model,
                    action_code, compensatable, status, dependency_order, created_by
                ) VALUES (?, ?, ?, 99, 'REVOKE', 'PERPETUAL', 'TERMINATE', true, 'PENDING', 1, 'w23-it')
                """, UUID.randomUUID(), TENANT_A, docId));

        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO fulfilment_requests (
                    id, tenant_id, document_id, unit_no, operation, license_model,
                    action_code, compensatable, status, dependency_order, created_by
                ) VALUES (?, ?, ?, 98, 'REGENERATE', 'TERM_LICENSE', 'RENEW', true, 'PENDING', 1, 'w23-it')
                """, UUID.randomUUID(), TENANT_A, docId));
    }

    @Test
    @DisplayName("Flyway V1_39 migrates cleanly, executes manual non-cascading rollback removing version 1.39, and re-migrates cleanly pinned at target 1.39")
    void flywayV139MigrateRollbackAndRemigrate() throws Exception {
        try (Connection admin = POSTGRES.createConnection(""); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE cam_v139_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v139_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate up to target 1.39
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.39")
                .load()
                .migrate();

        assertThat(tableExists(rollbackJdbc, "fulfilment_requests")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.39")).isEqualTo(1);

        // 2. Execute manual rollback script and assert zero CASCADE
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_39__revert_fulfilment_requests.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(tableExists(rollbackJdbc, "fulfilment_requests")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.39")).isZero();

        // 3. Re-migrate cleanly pinned at target 1.39
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.39")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "fulfilment_requests")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.39")).isEqualTo(1);
    }

    @Test
    @DisplayName("DRG-1017: concurrent decomposeAndPersist serializes cleanly under document advisory lock with zero 500s/duplicates and 409 on conflict")
    void concurrentDecomposeSerializesCleanlyAndRejectsConflictsOnPostgres() throws Exception {
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-578-CONC-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(1)
                        .createdBy("w28-it")
                        .build()));
        UUID docId = seedAmendmentDocument(TENANT_A, contract.getId());

        DecomposeFulfillmentRequest req = new DecomposeFulfillmentRequest(docId, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true),
                new DecomposeUnitInput(2, LicenseModel.PERPETUAL, ActionCode.UPGRADE, null, null, EFF, ENT_END, true)));

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(threads);
        List<DecomposeFulfillmentResponse> responses = new ArrayList<>();
        try {
            List<Future<DecomposeFulfillmentResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String actor = "rep-578-conc-" + i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return service.decomposeAndPersist(TENANT_A, actor, req);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<DecomposeFulfillmentResponse> f : futures) {
                responses.add(f.get(15, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }

        // All 6 concurrent threads returned identical persisted IDs (3 rows: unit 1 PROVISION + unit 2 PROVISION & REVOKE)
        List<UUID> expectedIds = responses.getFirst().persistedRequests().stream()
                .map(fulfillmentRequestView -> fulfillmentRequestView.id())
                .toList();
        assertThat(expectedIds).hasSize(3);
        assertThat(responses).allSatisfy(r -> assertThat(
                r.persistedRequests().stream().map(fulfillmentRequestView -> fulfillmentRequestView.id()).toList())
                .containsExactlyElementsOf(expectedIds));
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM fulfilment_requests WHERE tenant_id = ? AND document_id = ?",
                Long.class, TENANT_A, docId)).isEqualTo(3L);

        // Conflicting payload for unit 1 (PERPETUAL instead of SUBSCRIPTION) -> 409 DECOMPOSITION_CONFLICT, 0 mutations
        DecomposeFulfillmentRequest conflicting = new DecomposeFulfillmentRequest(docId, List.of(
                new DecomposeUnitInput(1, LicenseModel.PERPETUAL, ActionCode.ADD, null, null, EFF, null, true)));
        assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_A, "rep-conflict", conflicting))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(FulfillmentDecompositionService.DECOMPOSITION_CONFLICT));
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM fulfilment_requests WHERE tenant_id = ? AND document_id = ?",
                Long.class, TENANT_A, docId)).isEqualTo(3L);
    }

    @Test
    @DisplayName("DRG-578 OQ9: SKU-replacement DOWNGRADE stores the REVOKE not_before as entitlementEndDate")
    void skuReplacementDowngradeStoresEntitlementEndDateAsNotBefore() {
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-578-DG-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("w23-it")
                        .build()));
        UUID docId = seedAmendmentDocument(TENANT_A, contract.getId());

        service.decomposeAndPersist(TENANT_A, "rep-578", new DecomposeFulfillmentRequest(docId, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, ENT_END, true))));

        assertThat(jdbc.queryForObject(
                "SELECT not_before FROM fulfilment_requests WHERE tenant_id = ? AND document_id = ? AND operation = 'REVOKE'",
                LocalDate.class, TENANT_A, docId)).isEqualTo(ENT_END);
    }

    /**
     * Regression check that pins current behaviour for rows written before the DRG-578 fix; it passes
     * against the fixed engine as-is (not a red-to-green test). Replaying over a stale REVOKE date must
     * surface the conflict: no masking and no backfill.
     */
    @Test
    @DisplayName("DRG-578 historical data: replay over a pre-fix REVOKE not_before is 409 DECOMPOSITION_CONFLICT and leaves rows untouched")
    void preFixRevokeNotBeforeConflictsOnReplayAndStoredRowsAreUntouched() {
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-578-HIST-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("w23-it")
                        .build()));
        UUID docId = seedAmendmentDocument(TENANT_A, contract.getId());
        UUID provisionId = UUID.randomUUID();
        UUID revokeId = UUID.randomUUID();

        // The two rows the pre-fix engine stored: REVOKE.not_before = effectiveDate, not entitlementEndDate.
        jdbc.update("""
                INSERT INTO fulfilment_requests (
                    id, tenant_id, document_id, unit_no, operation, license_model, action_code,
                    compensatable, status, dependency_order, not_before, requires_replacement_evidence, created_by
                ) VALUES (?, ?, ?, 1, 'PROVISION', 'SUBSCRIPTION', 'DOWNGRADE', true, 'PENDING', 1, NULL, false, 'pre-fix-it')
                """, provisionId, TENANT_A, docId);
        jdbc.update("""
                INSERT INTO fulfilment_requests (
                    id, tenant_id, document_id, unit_no, operation, license_model, action_code,
                    compensatable, status, dependency_order, not_before, requires_replacement_evidence, created_by
                ) VALUES (?, ?, ?, 1, 'REVOKE', 'SUBSCRIPTION', 'DOWNGRADE', false, 'SCHEDULED', 2, ?, true, 'pre-fix-it')
                """, revokeId, TENANT_A, docId, EFF);
        List<String> before = storedRows(docId);
        assertThat(before).hasSize(2);

        DecomposeFulfillmentRequest replay = new DecomposeFulfillmentRequest(docId, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, ENT_END, true)));
        assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_A, "rep-578", replay))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(FulfillmentDecompositionService.DECOMPOSITION_CONFLICT);
                });
        assertThat(storedRows(docId)).containsExactlyElementsOf(before);

        // Control: changing only the stored REVOKE date makes the same request replay idempotently,
        // so the stale date alone caused the conflict.
        jdbc.update("UPDATE fulfilment_requests SET not_before = ? WHERE id = ?", ENT_END, revokeId);
        List<String> corrected = storedRows(docId);
        assertThat(service.decomposeAndPersist(TENANT_A, "rep-578", replay).persistedRequests())
                .extracting(FulfillmentRequestView::id)
                .containsExactly(provisionId, revokeId);
        assertThat(storedRows(docId)).containsExactlyElementsOf(corrected);
    }

    /** Every column of every stored row, plus xmin so that even a same-value rewrite is visible. */
    private List<String> storedRows(UUID docId) {
        return jdbc.queryForList("""
                SELECT f.xmin::text || ' ' || f::text FROM fulfilment_requests f
                WHERE f.tenant_id = ? AND f.document_id = ? ORDER BY f.id
                """, String.class, TENANT_A, docId);
    }

    private UUID seedAmendmentDocument(UUID tenantId, UUID contractId) {
        UUID docId = UUID.randomUUID();
        UUID lifecycleChangeId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        String digest = "0".repeat(64);
        String provNum = "PROV-578-" + docId.toString().substring(0, 8);

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
            jdbc.update("""
                    INSERT INTO amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision,
                        intent, initiation_trigger, provisional_number, amendment_seq, amendment_number,
                        document_kind, amendment_mode, status, current_revision_no, signature_policy,
                        action_date, contract_effective_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest,
                        evidence_class, legal_hold, is_deleted, created_by
                    ) VALUES (
                        ?, ?, ?, ?, 1,
                        'AMEND', 'API', ?, 1, 'AMD-578-1',
                        'AMENDMENT', 'AMEND_IN_PLACE', 'EXECUTED', 1, 'CLICK_THROUGH',
                        DATE '2026-07-01', DATE '2026-07-01', 'USD',
                        0, 0, 0, 0, ?,
                        'STANDARD', false, false, 'w23-it'
                    )
                    """, docId, tenantId, contractId, lifecycleChangeId, provNum, digest);
            jdbc.update("""
                    INSERT INTO amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision,
                        target_quote_id, content_digest, inputs_snapshot_ref, status_at_close, created_by
                    ) VALUES (
                        ?, 1, ?, 1,
                        ?, ?, 'snapshot://w23-it', 'EXECUTED', 'w23-it'
                    )
                    """, docId, tenantId, quoteId, digest);
        });
        return docId;
    }

    private static void assertSqlState23514(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("23514"));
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
