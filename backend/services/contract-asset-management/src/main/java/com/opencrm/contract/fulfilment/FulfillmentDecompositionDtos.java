package com.opencrm.contract.fulfilment;

import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.LicenseModel;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DRG-578 request/response DTOs for action-aware fulfilment decomposition. */
public final class FulfillmentDecompositionDtos {

    private FulfillmentDecompositionDtos() {
    }

    /** Single commercial application unit input keyed on {@code (LicenseModel, ActionCode)}. */
    public record DecomposeUnitInput(
            int unitNo,
            LicenseModel licenseModel,
            ActionCode actionCode,
            Boolean skuReplacement,
            String catalogRelationshipRef,
            LocalDate effectiveDate,
            LocalDate entitlementEndDate,
            Boolean onPremMapped
    ) {
    }

    /** Request to decompose and idempotently persist fulfilment requests for a document. */
    public record DecomposeFulfillmentRequest(
            UUID documentId,
            List<DecomposeUnitInput> units
    ) {
    }

    /** Pure engine output for one planned fulfilment operation or explicit no-op. */
    public record PlannedFulfillmentOperation(
            int unitNo,
            FulfillmentOperation operation,
            LicenseModel licenseModel,
            ActionCode actionCode,
            boolean compensatable,
            FulfillmentRequestStatus status,
            int dependencyOrder,
            LocalDate notBefore,
            boolean requiresReplacementEvidence,
            String blockingReason,
            boolean noOp,
            String reservedOperation
    ) {
    }

    /** Persisted {@link FulfillmentRequest} read view. */
    public record FulfillmentRequestView(
            UUID id,
            UUID documentId,
            int unitNo,
            FulfillmentOperation operation,
            LicenseModel licenseModel,
            ActionCode actionCode,
            boolean compensatable,
            FulfillmentRequestStatus status,
            int dependencyOrder,
            LocalDate notBefore,
            boolean requiresReplacementEvidence,
            String blockingReason,
            Instant createdAt,
            String createdBy
    ) {
        public static FulfillmentRequestView from(FulfillmentRequest entity) {
            return new FulfillmentRequestView(
                    entity.getId(),
                    entity.getDocumentId(),
                    entity.getUnitNo(),
                    entity.getOperation(),
                    entity.getLicenseModel(),
                    entity.getActionCode(),
                    entity.isCompensatable(),
                    entity.getStatus(),
                    entity.getDependencyOrder(),
                    entity.getNotBefore(),
                    entity.isRequiresReplacementEvidence(),
                    entity.getBlockingReason(),
                    entity.getCreatedAt(),
                    entity.getCreatedBy());
        }
    }

    /** Deterministic response returned by {@code POST /api/v1/contracts/fulfilment-decomposition/decompose}. */
    public record DecomposeFulfillmentResponse(
            UUID documentId,
            List<FulfillmentRequestView> persistedRequests,
            List<PlannedFulfillmentOperation> noOpUnits,
            int blockedCount,
            boolean erpSyncDispatched,
            boolean orderServiceCalled
    ) {
    }
}
