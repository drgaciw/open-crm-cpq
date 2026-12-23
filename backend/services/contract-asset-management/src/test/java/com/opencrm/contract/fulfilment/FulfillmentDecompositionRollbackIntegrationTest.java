package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Mid-failure rollback of the fulfilment decomposition persist: a call that inserts a new row and
 * then hits a conflict must leave neither the new row nor any change to the stored ones.
 * The test method is deliberately not {@code @Transactional}, so only the service's own
 * transaction can roll the insert back.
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
@DisplayName("C18 fulfilment decomposition persist mid-failure rollback IT")
class FulfillmentDecompositionRollbackIntegrationTest {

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
    private static final LocalDate EFF = LocalDate.of(2026, 7, 1);

    @Autowired ContractHeaderRepository contracts;
    @Autowired FulfillmentDecompositionService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    @DisplayName("409 on a later unit rolls back the row already inserted by the same call and leaves stored rows untouched")
    void conflictAfterNewRowInsertRollsBackThatRowAndLeavesStoredRowUntouched() {
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-C18-RB-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("c18-it")
                        .build()));
        UUID docId = seedAmendmentDocument(TENANT_A, contract.getId());

        DecomposeUnitInput stored = new DecomposeUnitInput(
                1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true);
        DecomposeUnitInput conflicting = new DecomposeUnitInput(
                1, LicenseModel.PERPETUAL, ActionCode.ADD, null, null, EFF, null, true);
        DecomposeUnitInput added = new DecomposeUnitInput(
                2, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true);

        UUID storedId = service.decomposeAndPersist(TENANT_A, "rep-c18",
                new DecomposeFulfillmentRequest(docId, List.of(stored))).persistedRequests().getFirst().id();
        List<String> before = storedRows(docId);
        assertThat(before).hasSize(1);

        // Sequences are not rolled back, so this records that the new row really was inserted.
        jdbc.execute("CREATE SEQUENCE c18_insert_probe");
        try {
            jdbc.execute("""
                    CREATE FUNCTION c18_record_insert() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        PERFORM nextval(TG_ARGV[0]::regclass);
                        RETURN NEW;
                    END $$
                    """);
            jdbc.execute("CREATE TRIGGER c18_insert_probe_trg AFTER INSERT ON fulfilment_requests "
                    + "FOR EACH ROW WHEN (NEW.document_id = '" + docId + "'::uuid AND NEW.unit_no = 2) "
                    + "EXECUTE FUNCTION c18_record_insert('contract.c18_insert_probe')");
            assertThat(probeFired()).isFalse();

            // Order matters: unit 2 is inserted and flushed before unit 1 is found to conflict.
            assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_A, "rep-c18",
                    new DecomposeFulfillmentRequest(docId, List.of(added, conflicting))))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(ex.getErrorCode()).isEqualTo(FulfillmentDecompositionService.DECOMPOSITION_CONFLICT);
                    });

            assertThat(probeFired()).as("unit 2 INSERT reached the database").isTrue();
            assertThat(jdbc.queryForObject("SELECT last_value FROM c18_insert_probe", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM fulfilment_requests WHERE tenant_id = ? AND document_id = ? AND unit_no = 2",
                    Long.class, TENANT_A, docId)).as("unit 2 row after rollback").isZero();
            assertThat(storedRows(docId)).containsExactlyElementsOf(before);

            // Control: without the conflict the same new unit persists, so only the rollback removed it.
            DecomposeFulfillmentResponse accepted = service.decomposeAndPersist(TENANT_A, "rep-c18",
                    new DecomposeFulfillmentRequest(docId, List.of(added, stored)));
            assertThat(accepted.persistedRequests()).extracting(FulfillmentRequestView::unitNo).containsExactly(2, 1);
            assertThat(accepted.persistedRequests().getLast().id()).isEqualTo(storedId);
            assertThat(storedRows(docId)).hasSize(2).containsAll(before);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS c18_insert_probe_trg ON fulfilment_requests");
            jdbc.execute("DROP FUNCTION IF EXISTS c18_record_insert()");
            jdbc.execute("DROP SEQUENCE IF EXISTS c18_insert_probe");
        }
    }

    private boolean probeFired() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT is_called FROM c18_insert_probe", Boolean.class));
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
}
