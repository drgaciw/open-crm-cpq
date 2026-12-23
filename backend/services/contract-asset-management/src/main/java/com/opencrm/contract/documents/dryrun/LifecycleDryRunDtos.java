package com.opencrm.contract.documents.dryrun;

import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * DRG-551 read-only lifecycle dry-run preview (#667 D1-A shape) and reversibility check DTOs.
 */
public final class LifecycleDryRunDtos {

    private LifecycleDryRunDtos() {
    }

    /** Supported dry-run preview modes (#667 D1-A). */
    public enum DryRunMode {
        LIFECYCLE_CHANGE_PREVIEW,
        TRUE_UP_SNAPSHOT
    }

    /** Projected apply outcome without writing any database rows. */
    public enum DryRunApplyOutcome {
        WOULD_APPLY,
        WOULD_BLOCK
    }

    /** Reversibility remedy classification (OQ6 / OQ5 Option A; never VOID/delete/rate-period rewrite). */
    public enum ReversibilityRemedy {
        REMEDY_NEW_REVISION,
        REMEDY_CORRECTING_AMENDMENT,
        TERMINAL_NOT_REVERSIBLE
    }

    /** F9 true-up snapshot input, required for {@link DryRunMode#TRUE_UP_SNAPSHOT} (strictly omits entitlements and conversion price). */
    public record TrueUpSnapshotInput(
            String metricCode,
            BigDecimal committedQuantity,
            BigDecimal measuredQuantity,
            BigDecimal unitRate,
            String currencyCode
    ) {
    }

    /** Request to evaluate a read-only lifecycle dry-run preview. */
    public record DryRunPreviewRequest(
            DryRunMode mode,
            @NotNull UUID contractId,
            Long subscriptionId,
            Long expectedCommercialRevision,
            String pricebookVersion,
            String policyVersion,
            String configurationHash,
            @Valid TrueUpSnapshotInput trueUp
    ) {
    }

    /** Pinned reference metadata echoed on the dry-run preview. */
    public record DryRunPins(
            UUID contractId,
            Long subscriptionId,
            String pricebookVersion,
            String policyVersion,
            String configurationHash
    ) {
    }

    /** F9 true-up summary returned only in {@link DryRunMode#TRUE_UP_SNAPSHOT} (no entitlements/conversion price). */
    public record TrueUpSummary(
            String metricCode,
            BigDecimal committedQuantity,
            BigDecimal measuredQuantity,
            BigDecimal overageQuantity,
            BigDecimal unitRate,
            BigDecimal estimatedCharge,
            String currencyCode
    ) {
    }

    /** Explicit audit non-write disposition (#667 D1-A). */
    public record DryRunAuditDisposition(
            boolean chainAppended,
            boolean outboxStaged,
            String reason
    ) {
    }

    /** Exact #667 D1-A read-only dry-run preview response. */
    public record DryRunPreviewResponse(
            boolean dryRun,
            boolean persisted,
            boolean confirmedPrice,
            DryRunMode mode,
            DryRunPins pins,
            TrueUpSummary trueUp,
            long observedCommercialRevision,
            long projectedCommercialRevision,
            DryRunApplyOutcome applyOutcome,
            List<String> blockingCodes,
            DryRunAuditDisposition audit
    ) {
    }

    /** Read-only reversibility check response for an existing AmendmentDocument. */
    public record ReversibilityCheckResponse(
            UUID documentId,
            UUID contractId,
            AmendmentDocumentStatus currentStatus,
            Integer currentRevisionNo,
            ReversibilityRemedy remedy,
            boolean reversibleInPlace,
            boolean voidAllowed,
            boolean deleteAllowed,
            boolean ratePeriodRewriteAllowed,
            String guidance
    ) {
    }
}
