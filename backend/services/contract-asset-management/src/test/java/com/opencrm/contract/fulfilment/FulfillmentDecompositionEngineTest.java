package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentRequest;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeUnitInput;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.PlannedFulfillmentOperation;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-578 FulfillmentDecompositionEngine and FulfillmentDecompositionService unit tests")
class FulfillmentDecompositionEngineTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID DOC_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final LocalDate EFF = LocalDate.of(2026, 7, 1);
    private static final LocalDate ENT_END = LocalDate.of(2026, 9, 30);

    private final FulfillmentDecompositionEngine engine = new FulfillmentDecompositionEngine();

    @Test
    @DisplayName("ADD -> PROVISION, UPDATE -> MODIFY, NO_CHANGE -> noOp across license models")
    void addUpdateAndNoChange() {
        for (LicenseModel model : LicenseModel.values()) {
            List<PlannedFulfillmentOperation> add = engine.decompose(List.of(
                    new DecomposeUnitInput(1, model, ActionCode.ADD, null, null, EFF, null, true)));
            assertThat(add).hasSize(1);
            assertThat(add.getFirst().operation()).isEqualTo(FulfillmentOperation.PROVISION);
            assertThat(add.getFirst().compensatable()).isTrue();
            assertThat(add.getFirst().status()).isEqualTo(FulfillmentRequestStatus.PENDING);
            assertThat(add.getFirst().dependencyOrder()).isEqualTo(1);

            List<PlannedFulfillmentOperation> upd = engine.decompose(List.of(
                    new DecomposeUnitInput(1, model, ActionCode.UPDATE, null, null, EFF, null, true)));
            assertThat(upd).hasSize(1);
            assertThat(upd.getFirst().operation()).isEqualTo(FulfillmentOperation.MODIFY);
            assertThat(upd.getFirst().compensatable()).isTrue();
        }

        List<PlannedFulfillmentOperation> noChange = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.NO_CHANGE, null, null, EFF, null, true)));
        assertThat(noChange).hasSize(1);
        assertThat(noChange.getFirst().noOp()).isTrue();
        assertThat(noChange.getFirst().operation()).isNull();
    }

    @Test
    @DisplayName("hold check: SUSPEND and RESUME stay a single MODIFY, with no dedicated split")
    void holdSuspendAndResumeStaySingleModify() {
        for (ActionCode action : List.of(ActionCode.SUSPEND, ActionCode.RESUME)) {
            List<PlannedFulfillmentOperation> planned = engine.decompose(List.of(
                    new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, action, null, null, EFF, null, true)));
            assertThat(planned).hasSize(1);
            assertThat(planned.getFirst().operation()).isEqualTo(FulfillmentOperation.MODIFY);
            assertThat(planned.getFirst().status()).isEqualTo(FulfillmentRequestStatus.PENDING);
        }
    }

    @Test
    @DisplayName("RENEW matrix: SUBSCRIPTION noOp (EXTEND reserved), TERM_LICENSE REGENERATE non-compensatable, MAINTENANCE MODIFY, PERPETUAL BLOCKED")
    void renewMatrixByLicenseModel() {
        // SUBSCRIPTION -> noOp with EXTEND reserved & unemitted (OQ1)
        PlannedFulfillmentOperation sub = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.RENEW, null, null, EFF, null, true))).getFirst();
        assertThat(sub.noOp()).isTrue();
        assertThat(sub.operation()).isNull();
        assertThat(sub.reservedOperation()).isEqualTo("EXTEND");

        // TERM_LICENSE -> REGENERATE, compensatable = false (OQ5)
        PlannedFulfillmentOperation term = engine.decompose(List.of(
                new DecomposeUnitInput(2, LicenseModel.TERM_LICENSE, ActionCode.RENEW, null, null, EFF, null, true))).getFirst();
        assertThat(term.noOp()).isFalse();
        assertThat(term.operation()).isEqualTo(FulfillmentOperation.REGENERATE);
        assertThat(term.compensatable()).isFalse();
        assertThat(term.status()).isEqualTo(FulfillmentRequestStatus.PENDING);

        // MAINTENANCE -> MODIFY
        PlannedFulfillmentOperation maint = engine.decompose(List.of(
                new DecomposeUnitInput(3, LicenseModel.MAINTENANCE, ActionCode.RENEW, null, null, EFF, null, true))).getFirst();
        assertThat(maint.operation()).isEqualTo(FulfillmentOperation.MODIFY);
        assertThat(maint.compensatable()).isTrue();

        // PERPETUAL -> BLOCKED (PERPETUAL_RENEW_UNSUPPORTED)
        PlannedFulfillmentOperation perp = engine.decompose(List.of(
                new DecomposeUnitInput(4, LicenseModel.PERPETUAL, ActionCode.RENEW, null, null, EFF, null, true))).getFirst();
        assertThat(perp.status()).isEqualTo(FulfillmentRequestStatus.BLOCKED);
        assertThat(perp.blockingReason()).isEqualTo(FulfillmentDecompositionEngine.PERPETUAL_RENEW_UNSUPPORTED);
    }

    @Test
    @DisplayName("DOWNGRADE qty-only -> MODIFY; SKU-replacement requires catalogRelationshipRef (422) and emits 2-step PROVISION then scheduled REVOKE")
    void downgradeQtyOnlyVsSkuReplacement() {
        PlannedFulfillmentOperation qtyOnly = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, false, null, EFF, null, true))).getFirst();
        assertThat(qtyOnly.operation()).isEqualTo(FulfillmentOperation.MODIFY);
        assertThat(qtyOnly.compensatable()).isTrue();

        assertThatThrownBy(() -> engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, " ", EFF, null, true))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(FulfillmentDecompositionEngine.CATALOG_RELATIONSHIP_REQUIRED);
                });

        List<PlannedFulfillmentOperation> twoStep = engine.decompose(List.of(
                new DecomposeUnitInput(2, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, null, true)));
        assertThat(twoStep).hasSize(2);
        assertThat(twoStep.get(0).operation()).isEqualTo(FulfillmentOperation.PROVISION);
        assertThat(twoStep.get(0).dependencyOrder()).isEqualTo(1);
        assertThat(twoStep.get(0).compensatable()).isTrue();
        assertThat(twoStep.get(0).status()).isEqualTo(FulfillmentRequestStatus.PENDING);

        assertThat(twoStep.get(1).operation()).isEqualTo(FulfillmentOperation.REVOKE);
        assertThat(twoStep.get(1).dependencyOrder()).isEqualTo(2);
        assertThat(twoStep.get(1).compensatable()).isFalse();
        assertThat(twoStep.get(1).status()).isEqualTo(FulfillmentRequestStatus.SCHEDULED);
        assertThat(twoStep.get(1).notBefore()).isEqualTo(EFF);
        assertThat(twoStep.get(1).requiresReplacementEvidence()).isTrue();
    }

    @Test
    @DisplayName("DRG-578 OQ3/OQ9: SKU-replacement DOWNGRADE does not schedule REVOKE before a later entitlementEndDate")
    void skuReplacementDowngradeWaitsForEntitlementEndDate() {
        List<PlannedFulfillmentOperation> steps = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, ENT_END, true)));

        assertThat(steps).extracting(PlannedFulfillmentOperation::operation)
                .containsExactly(FulfillmentOperation.PROVISION, FulfillmentOperation.REVOKE);
        assertThat(steps).extracting(PlannedFulfillmentOperation::dependencyOrder).containsExactly(1, 2);
        assertThat(steps).extracting(PlannedFulfillmentOperation::requiresReplacementEvidence).containsExactly(false, true);
        assertThat(steps.get(1).status()).isEqualTo(FulfillmentRequestStatus.SCHEDULED);
        assertThat(steps.get(1).compensatable()).isFalse();
        assertThat(steps.get(0).notBefore()).isNull();
        assertThat(steps.get(1).notBefore()).isEqualTo(ENT_END);
    }

    @Test
    @DisplayName("DRG-578 OQ3: SKU-replacement DOWNGRADE without entitlementEndDate falls back to effectiveDate")
    void skuReplacementDowngradeWithoutEndDateFallsBackToEffectiveDate() {
        List<PlannedFulfillmentOperation> steps = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, null, true)));

        assertThat(steps).extracting(PlannedFulfillmentOperation::dependencyOrder).containsExactly(1, 2);
        assertThat(steps).extracting(PlannedFulfillmentOperation::requiresReplacementEvidence).containsExactly(false, true);
        assertThat(steps.get(1).notBefore()).isEqualTo(EFF);
    }

    @Test
    @DisplayName("DRG-578 OQ9: persisted SKU-replacement DOWNGRADE REVOKE row carries entitlementEndDate as notBefore")
    void persistedSkuReplacementDowngradeRevokeCarriesEntitlementEndDate() {
        AmendmentDocumentRepository docRepo = mock(AmendmentDocumentRepository.class);
        FulfillmentRequestRepository reqRepo = mock(FulfillmentRequestRepository.class);
        FulfillmentDecompositionService service = new FulfillmentDecompositionService(docRepo, reqRepo, engine);
        AmendmentDocument doc = AmendmentDocument.builder().id(DOC_ID).tenantId(TENANT_A).deleted(false).build();
        when(docRepo.findById(DOC_ID)).thenReturn(Optional.of(doc));
        when(reqRepo.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        DecomposeFulfillmentResponse response = service.decomposeAndPersist(TENANT_A, "rep-1",
                new DecomposeFulfillmentRequest(DOC_ID, List.of(new DecomposeUnitInput(
                        1, LicenseModel.SUBSCRIPTION, ActionCode.DOWNGRADE, true, "CAT-REL-1", EFF, ENT_END, true))));

        assertThat(response.persistedRequests())
                .filteredOn(row -> row.operation() == FulfillmentOperation.REVOKE)
                .singleElement()
                .satisfies(row -> assertThat(row.notBefore()).isEqualTo(ENT_END));
    }

    @Test
    @DisplayName("UPGRADE/SWAP emit 2-step create-before-terminate; REMOVE/TERMINATE emit single shared non-compensatable REVOKE")
    void upgradeSwapRemoveAndTerminate() {
        for (ActionCode code : List.of(ActionCode.UPGRADE, ActionCode.SWAP)) {
            List<PlannedFulfillmentOperation> steps = engine.decompose(List.of(
                    new DecomposeUnitInput(1, LicenseModel.PERPETUAL, code, null, null, EFF, ENT_END, true)));
            assertThat(steps).hasSize(2);
            assertThat(steps.get(0).operation()).isEqualTo(FulfillmentOperation.PROVISION);
            assertThat(steps.get(0).dependencyOrder()).isEqualTo(1);
            assertThat(steps.get(0).compensatable()).isTrue();
            assertThat(steps.get(1).operation()).isEqualTo(FulfillmentOperation.REVOKE);
            assertThat(steps.get(1).dependencyOrder()).isEqualTo(2);
            assertThat(steps.get(1).compensatable()).isFalse();
            assertThat(steps.get(1).status()).isEqualTo(FulfillmentRequestStatus.SCHEDULED);
            assertThat(steps.get(1).notBefore()).isEqualTo(ENT_END);
            assertThat(steps.get(1).requiresReplacementEvidence()).isTrue();
        }

        // REMOVE with no date -> PENDING REVOKE; TERMINATE with entitlementEndDate -> SCHEDULED REVOKE
        PlannedFulfillmentOperation removeNow = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.REMOVE, null, null, null, null, true))).getFirst();
        assertThat(removeNow.operation()).isEqualTo(FulfillmentOperation.REVOKE);
        assertThat(removeNow.compensatable()).isFalse();
        assertThat(removeNow.status()).isEqualTo(FulfillmentRequestStatus.PENDING);

        PlannedFulfillmentOperation termScheduled = engine.decompose(List.of(
                new DecomposeUnitInput(2, LicenseModel.PERPETUAL, ActionCode.TERMINATE, null, null, EFF, ENT_END, true))).getFirst();
        assertThat(termScheduled.operation()).isEqualTo(FulfillmentOperation.REVOKE);
        assertThat(termScheduled.compensatable()).isFalse();
        assertThat(termScheduled.status()).isEqualTo(FulfillmentRequestStatus.SCHEDULED);
        assertThat(termScheduled.notBefore()).isEqualTo(ENT_END);
    }

    @Test
    @DisplayName("unmapped on-prem unit emits BLOCKED (UNMAPPED_ON_PREM_UNIT) while preserving all other planned units")
    void unmappedOnPremBlocksWithoutDiscardingCommittedUnits() {
        List<PlannedFulfillmentOperation> ops = engine.decompose(List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true),
                new DecomposeUnitInput(2, LicenseModel.PERPETUAL, ActionCode.ADD, null, null, EFF, null, false),
                new DecomposeUnitInput(3, LicenseModel.TERM_LICENSE, ActionCode.RENEW, null, null, EFF, null, false)));

        assertThat(ops).hasSize(3);
        assertThat(ops.get(0).status()).isEqualTo(FulfillmentRequestStatus.PENDING);
        assertThat(ops.get(0).operation()).isEqualTo(FulfillmentOperation.PROVISION);

        assertThat(ops.get(1).status()).isEqualTo(FulfillmentRequestStatus.BLOCKED);
        assertThat(ops.get(1).blockingReason()).isEqualTo(FulfillmentDecompositionEngine.UNMAPPED_ON_PREM_UNIT);

        assertThat(ops.get(2).status()).isEqualTo(FulfillmentRequestStatus.BLOCKED);
        assertThat(ops.get(2).operation()).isEqualTo(FulfillmentOperation.REGENERATE);
        assertThat(ops.get(2).compensatable()).isFalse();
        assertThat(ops.get(2).blockingReason()).isEqualTo(FulfillmentDecompositionEngine.UNMAPPED_ON_PREM_UNIT);
    }

    @Test
    @DisplayName("service replays existing persisted rows idempotently, enforces tenant isolation, and reports erpSyncDispatched=false / orderServiceCalled=false")
    void serviceIdempotencyAndTenantIsolation() {
        AmendmentDocumentRepository docRepo = mock(AmendmentDocumentRepository.class);
        FulfillmentRequestRepository reqRepo = mock(FulfillmentRequestRepository.class);
        FulfillmentDecompositionService service = new FulfillmentDecompositionService(docRepo, reqRepo, engine);

        AmendmentDocument doc = AmendmentDocument.builder().id(DOC_ID).tenantId(TENANT_A).deleted(false).build();
        when(docRepo.findById(DOC_ID)).thenReturn(Optional.of(doc));

        FulfillmentRequest existing = FulfillmentRequest.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .documentId(DOC_ID)
                .unitNo(1)
                .operation(FulfillmentOperation.PROVISION)
                .licenseModel(LicenseModel.SUBSCRIPTION)
                .actionCode(ActionCode.ADD)
                .compensatable(true)
                .status(FulfillmentRequestStatus.PENDING)
                .dependencyOrder(1)
                .createdAt(Instant.now())
                .createdBy("rep-1")
                .build();
        when(reqRepo.findByTenantIdAndDocumentIdAndUnitNoAndOperation(TENANT_A, DOC_ID, 1, FulfillmentOperation.PROVISION))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(reqRepo.saveAndFlush(any())).thenReturn(existing);

        DecomposeFulfillmentRequest req = new DecomposeFulfillmentRequest(DOC_ID, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true),
                new DecomposeUnitInput(2, LicenseModel.SUBSCRIPTION, ActionCode.RENEW, null, null, EFF, null, true)));

        DecomposeFulfillmentResponse first = service.decomposeAndPersist(TENANT_A, "rep-1", req);
        DecomposeFulfillmentResponse replay = service.decomposeAndPersist(TENANT_A, "rep-1", req);

        assertThat(first.erpSyncDispatched()).isFalse();
        assertThat(first.orderServiceCalled()).isFalse();
        assertThat(first.persistedRequests()).hasSize(1);
        assertThat(first.noOpUnits()).hasSize(1);
        assertThat(first.noOpUnits().getFirst().reservedOperation()).isEqualTo("EXTEND");
        assertThat(replay.persistedRequests().getFirst().id()).isEqualTo(first.persistedRequests().getFirst().id());
        verify(reqRepo, times(1)).saveAndFlush(any());

        // Cross-tenant document -> 404 ResourceNotFoundException
        assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_B, "rep-2", req))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.listByDocument(TENANT_B, DOC_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("DRG-1017: service recovers cleanly from unique conflict on identical replay and returns 409 DECOMPOSITION_CONFLICT on mismatch")
    void serviceConflictRecoveryAndMismatchRefusal() {
        AmendmentDocumentRepository docRepo = mock(AmendmentDocumentRepository.class);
        FulfillmentRequestRepository reqRepo = mock(FulfillmentRequestRepository.class);
        FulfillmentDecompositionService service = new FulfillmentDecompositionService(docRepo, reqRepo, engine);

        AmendmentDocument doc = AmendmentDocument.builder().id(DOC_ID).tenantId(TENANT_A).deleted(false).build();
        when(docRepo.findById(DOC_ID)).thenReturn(Optional.of(doc));

        FulfillmentRequest persisted = FulfillmentRequest.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .documentId(DOC_ID)
                .unitNo(1)
                .operation(FulfillmentOperation.PROVISION)
                .licenseModel(LicenseModel.SUBSCRIPTION)
                .actionCode(ActionCode.ADD)
                .compensatable(true)
                .status(FulfillmentRequestStatus.PENDING)
                .dependencyOrder(1)
                .createdAt(Instant.now())
                .createdBy("rep-1")
                .build();

        // Simulate concurrent DataIntegrityViolationException -> recovered cleanly in fresh read path
        when(reqRepo.findByTenantIdAndDocumentIdAndUnitNoAndOperation(TENANT_A, DOC_ID, 1, FulfillmentOperation.PROVISION))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(persisted));
        when(reqRepo.saveAndFlush(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("23505"));

        DecomposeFulfillmentRequest identical = new DecomposeFulfillmentRequest(DOC_ID, List.of(
                new DecomposeUnitInput(1, LicenseModel.SUBSCRIPTION, ActionCode.ADD, null, null, EFF, null, true)));
        DecomposeFulfillmentResponse recovered = service.decomposeAndPersist(TENANT_A, "rep-2", identical);
        assertThat(recovered.persistedRequests()).hasSize(1);
        assertThat(recovered.persistedRequests().getFirst().id()).isEqualTo(persisted.getId());

        // Conflicting licenseModel for same (documentId, unitNo, operation) -> 409 DECOMPOSITION_CONFLICT
        when(reqRepo.findByTenantIdAndDocumentIdAndUnitNoAndOperation(TENANT_A, DOC_ID, 1, FulfillmentOperation.PROVISION))
                .thenReturn(Optional.of(persisted));
        DecomposeFulfillmentRequest conflicting = new DecomposeFulfillmentRequest(DOC_ID, List.of(
                new DecomposeUnitInput(1, LicenseModel.PERPETUAL, ActionCode.ADD, null, null, EFF, null, true)));
        assertThatThrownBy(() -> service.decomposeAndPersist(TENANT_A, "rep-2", conflicting))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(FulfillmentDecompositionService.DECOMPOSITION_CONFLICT);
                });
    }
}
