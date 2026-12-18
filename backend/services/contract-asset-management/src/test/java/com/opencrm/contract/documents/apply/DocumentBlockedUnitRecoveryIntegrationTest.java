package com.opencrm.contract.documents.apply;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 25 W25.1 (DRG-627) Docker PostgreSQL 16 integration tests covering all 9 proposed ACs:
 * <ul>
 *   <li>AC1: Read-only dry-run explains R1_UNCHANGED_RETRY &amp; hold with zero DB writes</li>
 *   <li>AC6: Held commit returns HTTP 503 ASSET_LIFECYCLE_HOLD with audited event and zero mutations</li>
 *   <li>AC2/AC3: R1 commit after external contract link repair applies ONLY unit 2, leaves APPLIED sibling
 *       untouched, preserves prior APPLY_UNIT_BLOCKED + block_reason + digest, finalizes document to APPLIED,
 *       and proves subsequent {@link DocumentApplyOrchestrator#apply} replays cleanly ({@code replayed=true})</li>
 *   <li>AC4/AC5: R3 refusal, changed signed content 409 DIGEST_CONFLICT, foreign tenant 404, missing
 *       {@code Internal.Invoke} role 403, and concurrent {@code :recover} advisory-lock serialization</li>
 *   <li>AC7: PostgreSQL failure injection rolls back recovery unit atomically with exact before/after
 *       row-count reconciliation across all 5 tables</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"
})
@DisplayName("Wave 25 W25.1 PostgreSQL 16 DRG-627 S4 blocked-unit recovery dry-run, R1 commit, hold, concurrency & rollback IT")
class DocumentBlockedUnitRecoveryIntegrationTest {

    private static final String HASH = "ab".repeat(32);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=contract";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private DocumentApplyOrchestrator orchestrator;
    @Autowired private DocumentBlockedUnitRecoveryService recoveryService;
    @Autowired private WebApplicationContext webContext;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @MockitoBean
    private AssetLifecycleReadiness readiness;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(readiness.isReady()).thenReturn(true);
        when(readiness.isTenantScoped()).thenReturn(false);
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("AC1 & AC6: dry-run explains R1 and hold with zero writes; held commit returns 503 ASSET_LIFECYCLE_HOLD with audit and zero mutation")
    void dryRunZeroWritesAndHeldCommitReturns503() throws Exception {
        SeededCase sc = seedAndBlockUnit2Unset();
        // Hold becomes active before dry-run / recovery commit
        when(readiness.isReady()).thenReturn(false);

        long eventsBefore = count("select count(*) from amendment_document_events where document_id = ?", sc.documentId);
        long ledgerBefore = count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId);
        long periodsBefore = countRatePeriods(sc.documentId);

        String internalToken = TestTokens.service("recovery-tool", "Internal.Invoke").tenant(sc.tenant.toString()).bearer();

        // 1. Dry-run via HTTP explains R1 + hold and writes zero rows
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recovery-dry-run", sc.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, internalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recoveryClass").value("R1_UNCHANGED_RETRY"))
                .andExpect(jsonPath("$.data.originalBlockReason").value("TARGET_CONTRACT_UNSET"))
                .andExpect(jsonPath("$.data.holdActive").value(true))
                .andExpect(jsonPath("$.data.eligibleForCommit").value(false))
                .andExpect(jsonPath("$.data.membershipStatus").value("UNSET"));

        assertThat(count("select count(*) from amendment_document_events where document_id = ?", sc.documentId))
                .isEqualTo(eventsBefore);
        assertThat(count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId))
                .isEqualTo(ledgerBefore);
        assertThat(countRatePeriods(sc.documentId)).isEqualTo(periodsBefore);

        // 2. Held commit via HTTP -> 503 ASSET_LIFECYCLE_HOLD + append-only APPLY_UNIT_RECOVERY_HELD, zero mutations
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", sc.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, internalToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("ASSET_LIFECYCLE_HOLD"));

        assertThat(unitStatus(sc.documentId, 2)).isEqualTo("BLOCKED");
        assertThat(docStatus(sc.documentId)).isEqualTo("PARTIALLY_APPLIED");
        assertThat(count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId))
                .isEqualTo(ledgerBefore);
        assertThat(countRatePeriods(sc.documentId)).isEqualTo(periodsBefore);
        assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'APPLY_UNIT_RECOVERY_HELD'",
                sc.documentId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("AC2 & AC3: R1 commit after external contract repair applies only unit 2, leaves sibling untouched, preserves block evidence, and orchestrator apply replays cleanly")
    void r1CommitAfterContractRepairPreservesSiblingAndOrchestratorReplays() throws Exception {
        SeededCase sc = seedAndBlockUnit2Unset();
        String siblingLedgerDigest = jdbc.queryForObject(
                "select apply_key_digest from document_apply_ledger where document_id = ? and unit_no = 1",
                String.class, sc.documentId);
        Long siblingRatePeriodId = jdbc.queryForObject("""
                select p.id from subscription_rate_periods p
                join subscriptions s on s.id = p.subscription_id
                where s.uuid = ?
                """, Long.class, sc.sub1.toString());
        String unit2DigestBefore = jdbc.queryForObject(
                "select apply_key_digest from amendment_application_units where document_id = ? and unit_no = 2",
                String.class, sc.documentId);

        // External data repair links subscription 2 to the document's contract in the same tenant
        jdbc.update("update subscriptions set contract_id = ? where uuid = ?", sc.contractId, sc.sub2.toString());

        String internalToken = TestTokens.service("recovery-tool", "Internal.Invoke").tenant(sc.tenant.toString()).bearer();

        // Dry-run now reports MATCHED & eligibleForCommit=true with zero writes
        long eventsBefore = count("select count(*) from amendment_document_events where document_id = ?", sc.documentId);
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recovery-dry-run", sc.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, internalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recoveryClass").value("R1_UNCHANGED_RETRY"))
                .andExpect(jsonPath("$.data.membershipStatus").value("MATCHED"))
                .andExpect(jsonPath("$.data.eligibleForCommit").value(true))
                .andExpect(jsonPath("$.data.expectedEffects.resultingDocumentStatus").value("APPLIED"));
        assertThat(count("select count(*) from amendment_document_events where document_id = ?", sc.documentId))
                .isEqualTo(eventsBefore);

        // R1 commit via HTTP
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", sc.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, internalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andExpect(jsonPath("$.data.documentStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data.unitStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data.previousCommercialRevision").value(0))
                .andExpect(jsonPath("$.data.appliedCommercialRevision").value(1));

        // Sibling unit 1 completely untouched
        assertThat(jdbc.queryForObject(
                "select apply_key_digest from document_apply_ledger where document_id = ? and unit_no = 1",
                String.class, sc.documentId)).isEqualTo(siblingLedgerDigest);
        assertThat(jdbc.queryForObject("""
                select p.id from subscription_rate_periods p
                join subscriptions s on s.id = p.subscription_id
                where s.uuid = ?
                """, Long.class, sc.sub1.toString())).isEqualTo(siblingRatePeriodId);
        assertThat(subRevision(sc.sub1)).isEqualTo(1L);

        // Unit 2 applied, historical block_reason + digest + APPLY_UNIT_BLOCKED event preserved append-only
        assertThat(unitStatus(sc.documentId, 2)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select block_reason from amendment_application_units where document_id = ? and unit_no = 2",
                String.class, sc.documentId)).isEqualTo("TARGET_CONTRACT_UNSET");
        assertThat(jdbc.queryForObject(
                "select apply_key_digest from amendment_application_units where document_id = ? and unit_no = 2",
                String.class, sc.documentId)).isEqualTo(unit2DigestBefore);
        assertThat(subRevision(sc.sub2)).isEqualTo(1L);
        assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'APPLY_UNIT_BLOCKED' and unit_no = 2",
                sc.documentId)).isEqualTo(1L);
        assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'APPLY_UNIT_RECOVERY_COMMITTED' and unit_no = 2",
                sc.documentId)).isEqualTo(1L);
        assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'DOCUMENT_RECOVERY_FINALIZED'",
                sc.documentId)).isEqualTo(1L);
        assertThat(docStatus(sc.documentId)).isEqualTo("APPLIED");

        // Subsequent DocumentApplyOrchestrator.apply(...) replays cleanly (replayed=true, 0 duplicate effects)
        long ledgerAfterRecovery = count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId);
        long eventsAfterRecovery = count("select count(*) from amendment_document_events where document_id = ?", sc.documentId);
        ApplyResult replay = orchestrator.apply(new ApplyCommand(sc.documentId, sc.tenant, "quote-service",
                "ROLE_INTERNAL_INVOKE", "corr-replay", Map.of()));
        assertThat(replay.status()).isEqualTo(AmendmentDocumentStatus.APPLIED);
        assertThat(replay.replayed()).isTrue();
        assertThat(count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId))
                .isEqualTo(ledgerAfterRecovery);
        assertThat(count("select count(*) from amendment_document_events where document_id = ?", sc.documentId))
                .isEqualTo(eventsAfterRecovery);
    }

    @Test
    @DisplayName("AC4 & AC5: R3 refusal, changed signed content 409 DIGEST_CONFLICT, foreign tenant 404, and missing Internal.Invoke 403")
    void r3RefusalDigestConflictForeignTenantAndRoleEnforcement() throws Exception {
        // 1. V3 block (stale observed revision) -> R3_CORRECTING_AMENDMENT refusal 409
        SeededCase v3Case = seed(UUID.randomUUID(), false);
        jdbc.update("update subscriptions set commercial_revision = 5 where uuid = ?", v3Case.sub2.toString());
        ApplyResult partialV3 = orchestrator.apply(new ApplyCommand(v3Case.documentId, v3Case.tenant, "quote-service",
                "ROLE_INTERNAL_INVOKE", "corr-v3", Map.of()));
        assertThat(partialV3.status()).isEqualTo(AmendmentDocumentStatus.PARTIALLY_APPLIED);

        String v3Token = TestTokens.service("recovery-tool", "Internal.Invoke").tenant(v3Case.tenant.toString()).bearer();
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", v3Case.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, v3Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("RECOVERY_REQUIRES_CORRECTING_AMENDMENT"));
        assertThat(unitStatus(v3Case.documentId, 2)).isEqualTo("BLOCKED");
        assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'APPLY_UNIT_RECOVERY_REFUSED'",
                v3Case.documentId)).isEqualTo(1L);

        // 2. Missing Internal.Invoke role (CPQ.User) -> 403; anonymous -> 401; foreign tenant -> 404
        String nonInternal = TestTokens.user("rep", "CPQ.User").tenant(v3Case.tenant.toString()).bearer();
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recovery-dry-run", v3Case.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, nonInternal))
                .andExpect(status().isForbidden());
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", v3Case.documentId, 2))
                .andExpect(status().isUnauthorized());

        String foreignTenant = TestTokens.service("recovery-tool", "Internal.Invoke")
                .tenant(UUID.randomUUID().toString()).bearer();
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", v3Case.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, foreignTenant))
                .andExpect(status().isNotFound());

        // 3. Tampered signed unit content -> 409 DIGEST_CONFLICT
        SeededCase digestCase = seedAndBlockUnit2Unset();
        jdbc.update("update amendment_application_units set observed_commercial_revision = 77 where document_id = ? and unit_no = 2",
                digestCase.documentId);
        String digestToken = TestTokens.service("recovery-tool", "Internal.Invoke")
                .tenant(digestCase.tenant.toString()).bearer();
        mvc.perform(post("/internal/v1/amendments/{id}/units/{unitNo}:recover", digestCase.documentId, 2)
                        .header(HttpHeaders.AUTHORIZATION, digestToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DIGEST_CONFLICT"));
    }

    @Test
    @DisplayName("AC4: concurrent :recover requests serialize deterministically under advisory lock with zero duplicate effects")
    void concurrentRecoverSerializesDeterministicallyWithoutDuplicates() throws Exception {
        SeededCase sc = seedAndBlockUnit2Unset();
        jdbc.update("update subscriptions set contract_id = ? where uuid = ?", sc.contractId, sc.sub2.toString());

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<DocumentBlockedUnitRecoveryDtos.RecoveryCommitResult> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return recoveryService.recover(new DocumentBlockedUnitRecoveryDtos.RecoveryCommand(
                        sc.documentId, 2, sc.tenant, "recovery-worker-1", "ROLE_INTERNAL_INVOKE", "corr-c1"));
            });
            Future<DocumentBlockedUnitRecoveryDtos.RecoveryCommitResult> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return recoveryService.recover(new DocumentBlockedUnitRecoveryDtos.RecoveryCommand(
                        sc.documentId, 2, sc.tenant, "recovery-worker-2", "ROLE_INTERNAL_INVOKE", "corr-c2"));
            });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var r1 = f1.get(20, TimeUnit.SECONDS);
            var r2 = f2.get(20, TimeUnit.SECONDS);

            // Exactly one APPLIED and one REPLAYED
            assertThat(java.util.List.of(r1.outcome(), r2.outcome()))
                    .containsExactlyInAnyOrder(
                            DocumentBlockedUnitRecoveryDtos.RecoveryOutcome.APPLIED,
                            DocumentBlockedUnitRecoveryDtos.RecoveryOutcome.REPLAYED);
            assertThat(count("select count(*) from document_apply_ledger where document_id = ? and unit_no = 2",
                    sc.documentId)).isEqualTo(1L);
            assertThat(count("select count(*) from amendment_document_events where document_id = ? and event_type = 'APPLY_UNIT_RECOVERY_COMMITTED'",
                    sc.documentId)).isEqualTo(1L);
            assertThat(countRatePeriods(sc.documentId)).isEqualTo(2L);
            assertThat(subRevision(sc.sub2)).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("AC7: PostgreSQL failure injection rolls back recovery atomically with exact before/after row-count reconciliation")
    void postgresFailureInjectionRollsBackRecoveryAtomically() {
        SeededCase sc = seedAndBlockUnit2Unset();
        jdbc.update("update subscriptions set contract_id = ? where uuid = ?", sc.contractId, sc.sub2.toString());

        long appliedUnitsBefore = count("select count(*) from amendment_application_units where document_id = ? and status = 'APPLIED'", sc.documentId);
        long blockedUnitsBefore = count("select count(*) from amendment_application_units where document_id = ? and status = 'BLOCKED'", sc.documentId);
        long ledgerBefore = count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId);
        long periodsBefore = countRatePeriods(sc.documentId);
        long sub2RevBefore = subRevision(sc.sub2);
        long eventsBefore = count("select count(*) from amendment_document_events where document_id = ?", sc.documentId);
        String docStatusBefore = docStatus(sc.documentId);

        jdbc.execute("""
                create function test_fail_recovery_commit_event() returns trigger language plpgsql as $$
                begin
                    if new.event_type = 'APPLY_UNIT_RECOVERY_COMMITTED' then
                        raise exception 'injected recovery commit audit failure';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger test_fail_recovery_commit_event
                before insert on amendment_document_events
                for each row execute function test_fail_recovery_commit_event()
                """);
        try {
            assertThatThrownBy(() -> recoveryService.recover(new DocumentBlockedUnitRecoveryDtos.RecoveryCommand(
                    sc.documentId, 2, sc.tenant, "recovery-tool", "ROLE_INTERNAL_INVOKE", "corr-fail")))
                    .isInstanceOf(RuntimeException.class);

            // Exact before/after reconciliation across every touched table
            assertThat(count("select count(*) from amendment_application_units where document_id = ? and status = 'APPLIED'", sc.documentId))
                    .isEqualTo(appliedUnitsBefore);
            assertThat(count("select count(*) from amendment_application_units where document_id = ? and status = 'BLOCKED'", sc.documentId))
                    .isEqualTo(blockedUnitsBefore);
            assertThat(count("select count(*) from document_apply_ledger where document_id = ?", sc.documentId))
                    .isEqualTo(ledgerBefore);
            assertThat(countRatePeriods(sc.documentId)).isEqualTo(periodsBefore);
            assertThat(subRevision(sc.sub2)).isEqualTo(sub2RevBefore);
            assertThat(count("select count(*) from amendment_document_events where document_id = ?", sc.documentId))
                    .isEqualTo(eventsBefore);
            assertThat(docStatus(sc.documentId)).isEqualTo(docStatusBefore);
        } finally {
            jdbc.execute("drop trigger test_fail_recovery_commit_event on amendment_document_events");
            jdbc.execute("drop function test_fail_recovery_commit_event()");
        }
    }

    private SeededCase seedAndBlockUnit2Unset() {
        SeededCase sc = seed(UUID.randomUUID(), true);
        ApplyResult partial = orchestrator.apply(new ApplyCommand(sc.documentId, sc.tenant, "quote-service",
                "ROLE_INTERNAL_INVOKE", "corr-initial", Map.of()));
        assertThat(partial.status()).isEqualTo(AmendmentDocumentStatus.PARTIALLY_APPLIED);
        assertThat(unitStatus(sc.documentId, 1)).isEqualTo("APPLIED");
        assertThat(unitStatus(sc.documentId, 2)).isEqualTo("BLOCKED");
        return sc;
    }

    private SeededCase seed(UUID tenant, boolean unsetSub2Contract) {
        UUID documentId = UUID.randomUUID();
        UUID contractId = UUID.randomUUID();
        UUID sub1 = UUID.randomUUID();
        UUID sub2 = UUID.randomUUID();
        UUID lifecycleId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("""
                    insert into contracts (id, tenant_id, contract_number, customer_account_id, term_model, start_date, end_date,
                        status, last_executed_seq, created_by)
                    values (?, ?, ?, ?, 'TERMED', '2026-01-01', '2026-12-31', 'ACTIVE', 1, 'test')
                    """, contractId, tenant, "C-" + contractId, customer);
            jdbc.update("""
                    insert into amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision, intent, initiation_trigger,
                        provisional_number, amendment_seq, amendment_number, document_kind, status, current_revision_no,
                        executed_revision_no, signature_policy, action_date, contract_effective_date, co_term_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest, evidence_class, created_by)
                    values (?, ?, ?, ?, 1, 'AMEND', 'MANUAL', ?, 1, ?, 'AMENDMENT', 'EXECUTED', 1, 1, 'NOT_REQUIRED',
                        '2026-06-01', '2026-06-01', '2026-12-31', 'USD', 0, 0, 0, 0, ?, 'STANDARD', 'test')
                    """, documentId, tenant, contractId, lifecycleId, "P-" + documentId, "C-A001-" + documentId.toString().substring(0, 6), HASH);
            jdbc.update("""
                    insert into amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision, target_quote_id, content_digest,
                        inputs_snapshot_ref, status_at_close, created_by)
                    values (?, 1, ?, 1, ?, ?, 'snapshot', 'EXECUTED', 'test')
                    """, documentId, tenant, quoteId, HASH);
            insertSub(sub1, customer, tenant, contractId);
            insertSub(sub2, customer, tenant, unsetSub2Contract ? null : contractId);
            insertUnit(documentId, tenant, 1, sub1);
            insertUnit(documentId, tenant, 2, sub2);
            insertLine(documentId, tenant, 1, sub1);
            insertLine(documentId, tenant, 2, sub2);
        });
        return new SeededCase(tenant, contractId, documentId, sub1, sub2);
    }

    private void insertSub(UUID uuid, UUID customer, UUID tenant, UUID contractId) {
        jdbc.update("""
                insert into subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
                    start_date, end_date, commercial_revision, customer_account_id, tenant_id, contract_id, created_by)
                values (?, ?, ?, ?, 'ACTIVE', 'Plan', '2026-01-01', '2026-12-31', 0, ?, ?, ?, 'test')
                """, uuid.toString(), "SUB-" + uuid, uuid.toString(), "Q-" + uuid, customer, tenant, contractId);
    }

    private void insertUnit(UUID documentId, UUID tenant, int unitNo, UUID sub) {
        jdbc.update("""
                insert into amendment_application_units (
                    document_id, unit_no, tenant_id, dependency_order, target_type, target_ref,
                    observed_commercial_revision, status, created_by)
                values (?, ?, ?, ?, 'SUBSCRIPTION', ?, 0, 'PENDING', 'test')
                """, documentId, unitNo, tenant, unitNo, sub.toString());
    }

    private void insertLine(UUID documentId, UUID tenant, int unitNo, UUID sub) {
        jdbc.update("""
                insert into amendment_document_lines (
                    id, tenant_id, document_id, revision_no, line_no, change_line_ref, action_code, business_category,
                    apply_target_type, target_subscription_id, quantity_semantics, start_qty, delta_qty, end_qty,
                    effective_from, effective_to, charge_type, price_as_of, product_external_id, pricebook_version,
                    configuration_hash, policy_slot, application_unit_no, created_by)
                values (?, ?, ?, 1, ?, ?, 'ADD', 'UPSELL', 'SUBSCRIPTION', ?, 'ABSOLUTE', 0, 1, 1,
                    '2026-06-01', '2026-12-31', 'RECURRING', 'EFFECTIVE_DATE', 'prod', 'pb-1', ?, 'AMENDMENT', ?, 'test')
                """, UUID.randomUUID(), tenant, documentId, unitNo, UUID.randomUUID(), sub, HASH, unitNo);
    }

    private long count(String sql, Object... args) {
        Long val = jdbc.queryForObject(sql, Long.class, args);
        return val == null ? 0L : val;
    }

    private long countRatePeriods(UUID documentId) {
        return count("""
                select count(*) from subscription_rate_periods
                where amendment_document_line_id in (select id from amendment_document_lines where document_id = ?)
                """, documentId);
    }

    private long subRevision(UUID subUuid) {
        return count("select commercial_revision from subscriptions where uuid = ?", subUuid.toString());
    }

    private String unitStatus(UUID documentId, int unitNo) {
        return jdbc.queryForObject(
                "select status from amendment_application_units where document_id = ? and unit_no = ?",
                String.class, documentId, unitNo);
    }

    private String docStatus(UUID documentId) {
        return jdbc.queryForObject("select status from amendment_documents where id = ?", String.class, documentId);
    }

    private record SeededCase(UUID tenant, UUID contractId, UUID documentId, UUID sub1, UUID sub2) {
    }
}
