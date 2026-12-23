package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeUnitInput;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.PlannedFulfillmentOperation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * DRG-578 pure action-aware fulfilment decomposition engine.
 *
 * <p>Keyed strictly on {@code (LicenseModel, ActionCode)} — never on {@code DealType} (OQ4).
 * {@link FulfillmentOperation#EXTEND} is reserved and never emitted in slice 1 (OQ1).
 * {@link FulfillmentOperation#REVOKE} and {@link FulfillmentOperation#REGENERATE} always have
 * {@code compensatable = false} (OQ5). Unmapped on-prem units emit {@code BLOCKED} while
 * preserving all already-planned units on the document (OQ6).
 */
@Component
public class FulfillmentDecompositionEngine {

    public static final String CATALOG_RELATIONSHIP_REQUIRED = "CATALOG_RELATIONSHIP_REQUIRED";
    public static final String INVALID_DECOMPOSITION_UNIT = "INVALID_DECOMPOSITION_UNIT";
    public static final String UNMAPPED_ON_PREM_UNIT = "UNMAPPED_ON_PREM_UNIT";
    public static final String PERPETUAL_RENEW_UNSUPPORTED = "PERPETUAL_RENEW_UNSUPPORTED";
    public static final String RESERVED_EXTEND = "EXTEND";

    public List<PlannedFulfillmentOperation> decompose(List<DecomposeUnitInput> units) {
        if (units == null || units.isEmpty()) {
            throw new BusinessException("At least one application unit is required for fulfilment decomposition",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_DECOMPOSITION_UNIT);
        }

        List<PlannedFulfillmentOperation> planned = new ArrayList<>();
        for (DecomposeUnitInput unit : units) {
            validateUnit(unit);
            planned.addAll(decomposeUnit(unit));
        }
        return List.copyOf(planned);
    }

    private List<PlannedFulfillmentOperation> decomposeUnit(DecomposeUnitInput unit) {
        LicenseModel model = unit.licenseModel();
        ActionCode action = unit.actionCode();

        if (action == ActionCode.NO_CHANGE) {
            return List.of(noOp(unit, null));
        }

        // OQ6: unmapped on-prem unit emits BLOCKED while preserving all other committed units.
        if (Boolean.FALSE.equals(unit.onPremMapped())
                && (model != LicenseModel.SUBSCRIPTION || action == ActionCode.CONVERT_METRIC)) {
            FulfillmentOperation blockedOp = operationForUnmappedBlock(model, action);
            return List.of(emitted(
                    unit,
                    blockedOp,
                    !blockedOp.isNonCompensatable(),
                    FulfillmentRequestStatus.BLOCKED,
                    1,
                    null,
                    false,
                    UNMAPPED_ON_PREM_UNIT));
        }

        return switch (action) {
            case ADD -> List.of(emitted(unit, FulfillmentOperation.PROVISION, true,
                    FulfillmentRequestStatus.PENDING, 1, null, false, null));

            case UPDATE, SUSPEND, RESUME -> List.of(emitted(unit, FulfillmentOperation.MODIFY, true,
                    FulfillmentRequestStatus.PENDING, 1, null, false, null));

            case RENEW -> decomposeRenew(unit, model);

            case DOWNGRADE -> decomposeDowngrade(unit);

            case UPGRADE, SWAP, CONVERT_METRIC -> createBeforeTerminate(
                    unit,
                    unit.entitlementEndDate() != null ? unit.entitlementEndDate() : unit.effectiveDate());

            case REMOVE, TERMINATE -> {
                LocalDate notBefore = unit.entitlementEndDate() != null
                        ? unit.entitlementEndDate() : unit.effectiveDate();
                FulfillmentRequestStatus status = notBefore != null
                        ? FulfillmentRequestStatus.SCHEDULED : FulfillmentRequestStatus.PENDING;
                yield List.of(emitted(unit, FulfillmentOperation.REVOKE, false,
                        status, 1, notBefore, false, null));
            }

            case NO_CHANGE -> List.of(noOp(unit, null));
        };
    }

    private List<PlannedFulfillmentOperation> decomposeRenew(DecomposeUnitInput unit, LicenseModel model) {
        return switch (model) {
            case SUBSCRIPTION -> List.of(noOp(unit, RESERVED_EXTEND));
            case TERM_LICENSE -> List.of(emitted(unit, FulfillmentOperation.REGENERATE, false,
                    FulfillmentRequestStatus.PENDING, 1, null, false, null));
            case MAINTENANCE -> List.of(emitted(unit, FulfillmentOperation.MODIFY, true,
                    FulfillmentRequestStatus.PENDING, 1, null, false, null));
            case PERPETUAL -> List.of(emitted(unit, FulfillmentOperation.MODIFY, true,
                    FulfillmentRequestStatus.BLOCKED, 1, null, false, PERPETUAL_RENEW_UNSUPPORTED));
        };
    }

    private List<PlannedFulfillmentOperation> decomposeDowngrade(DecomposeUnitInput unit) {
        if (!Boolean.TRUE.equals(unit.skuReplacement())) {
            return List.of(emitted(unit, FulfillmentOperation.MODIFY, true,
                    FulfillmentRequestStatus.PENDING, 1, null, false, null));
        }
        if (unit.catalogRelationshipRef() == null || unit.catalogRelationshipRef().isBlank()) {
            throw new BusinessException(
                    "SKU-replacement DOWNGRADE requires a non-blank catalogRelationshipRef (OQ3)",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    CATALOG_RELATIONSHIP_REQUIRED);
        }
        return createBeforeTerminate(
                unit,
                unit.entitlementEndDate() != null ? unit.entitlementEndDate() : unit.effectiveDate());
    }

    private List<PlannedFulfillmentOperation> createBeforeTerminate(DecomposeUnitInput unit, LocalDate revokeNotBefore) {
        PlannedFulfillmentOperation provision = emitted(
                unit,
                FulfillmentOperation.PROVISION,
                true,
                FulfillmentRequestStatus.PENDING,
                1,
                null,
                false,
                null);
        PlannedFulfillmentOperation revoke = emitted(
                unit,
                FulfillmentOperation.REVOKE,
                false,
                FulfillmentRequestStatus.SCHEDULED,
                2,
                revokeNotBefore,
                true,
                null);
        return List.of(provision, revoke);
    }

    private static FulfillmentOperation operationForUnmappedBlock(LicenseModel model, ActionCode action) {
        return switch (action) {
            case ADD, UPGRADE, SWAP, CONVERT_METRIC -> FulfillmentOperation.PROVISION;
            case RENEW -> model == LicenseModel.TERM_LICENSE
                    ? FulfillmentOperation.REGENERATE : FulfillmentOperation.MODIFY;
            case REMOVE, TERMINATE -> FulfillmentOperation.REVOKE;
            default -> FulfillmentOperation.MODIFY;
        };
    }

    private static void validateUnit(DecomposeUnitInput unit) {
        if (unit == null || unit.unitNo() < 1 || unit.licenseModel() == null || unit.actionCode() == null) {
            throw new BusinessException(
                    "Each fulfilment decomposition unit requires unitNo >= 1, licenseModel, and actionCode",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_DECOMPOSITION_UNIT);
        }
    }

    private static PlannedFulfillmentOperation emitted(DecomposeUnitInput unit,
                                                       FulfillmentOperation operation,
                                                       boolean requestedCompensatable,
                                                       FulfillmentRequestStatus status,
                                                       int dependencyOrder,
                                                       LocalDate notBefore,
                                                       boolean requiresReplacementEvidence,
                                                       String blockingReason) {
        // OQ5 invariant: REVOKE and REGENERATE are strictly non-compensatable.
        boolean compensatable = !operation.isNonCompensatable() && requestedCompensatable;
        return new PlannedFulfillmentOperation(
                unit.unitNo(),
                operation,
                unit.licenseModel(),
                unit.actionCode(),
                compensatable,
                status,
                dependencyOrder,
                notBefore,
                requiresReplacementEvidence,
                blockingReason,
                false,
                null);
    }

    private static PlannedFulfillmentOperation noOp(DecomposeUnitInput unit, String reservedOperation) {
        return new PlannedFulfillmentOperation(
                unit.unitNo(),
                null,
                unit.licenseModel(),
                unit.actionCode(),
                true,
                null,
                1,
                null,
                false,
                null,
                true,
                reservedOperation);
    }
}
