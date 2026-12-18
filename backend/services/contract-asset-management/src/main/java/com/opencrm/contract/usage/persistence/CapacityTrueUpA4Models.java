package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver.PolicyFieldOverride;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Domain models for DRG-1034 (Pricing A4 / F6: T09..T12) and DRG-570 (attested snapshot pinning,
 * dispute/incomplete window review holds, closed-period non-$0 protection, and linked correction revisions).
 */
public final class CapacityTrueUpA4Models {

    private CapacityTrueUpA4Models() {
    }

    public enum A4AssessmentState {
        FINALIZED,
        CORRECTION_PROPOSED,
        REVIEW_REQUIRED,
        CLOSED_PERIOD_ALREADY_FINALIZED
    }

    public enum ReviewHoldReason {
        NONE,
        UNATTESTED_SNAPSHOT_HOLD,
        DISPUTED_WINDOW_HOLD,
        INCOMPLETE_WINDOW_HOLD,
        SNAPSHOT_DIGEST_MISMATCH_HOLD,
        UNAUTHORIZED_CORRECTION_HOLD,
        POLICY_VALIDATION_HOLD
    }

    /** Server-side attested reading record pinned inside a frozen true-up meter snapshot. */
    public record ServerMeterReading(
            UUID readingId,
            BigDecimal quantity,
            String unitOfMeasure,
            Instant windowStart,
            Instant windowEnd,
            MeterReadingStatus status,
            String payloadDigest,
            boolean lateArrival,
            UUID supersedesReadingId) {
    }

    /** Server-side frozen meter snapshot record (never derived from client-supplied status). */
    public record ServerMeterSnapshot(
            UUID snapshotId,
            UUID tenantId,
            UUID contractId,
            String subscriptionId,
            String metricCode,
            String metricUnit,
            Instant windowStart,
            Instant windowEnd,
            TrueUpSnapshotStatus status,
            String snapshotDigest,
            boolean hasOpenDispute,
            List<ServerMeterReading> readings) {

        public ServerMeterSnapshot {
            readings = readings == null ? List.of() : List.copyOf(readings);
        }
    }

    /** Append-only review hold audit record when a disputed/incomplete/unattested snapshot cannot be assessed. */
    public record ReviewHoldRecord(
            UUID id,
            UUID tenantId,
            UUID snapshotId,
            String snapshotDigest,
            ReviewHoldReason reasonCode,
            String detail,
            String actor,
            Instant createdAt) {
    }

    /**
     * Immutable Pricing A4 assessment or linked correction revision pinning full evidence:
     * {@code {snapshotId, snapshotDigest, measurementWindow, entitlement, policyVersion, fieldSources,
     * packSize, rate, roundingRule, result}}.
     */
    public record A4AssessmentRecord(
            UUID assessmentId,
            UUID tenantId,
            UUID snapshotId,
            String snapshotDigest,
            UUID contractId,
            String subscriptionId,
            String metricCode,
            Instant windowStart,
            Instant windowEnd,
            A4AssessmentState state,
            ReviewHoldReason reviewHoldReason,
            boolean idempotentReplay,
            TrueUpOutcome outcome,
            TrueUpPricingMode pricingMode,
            String signedExceptionRef,
            int policyVersion,
            Map<String, String> fieldSources,
            MeasurementAggregation aggregation,
            String roundingRule,
            BigDecimal entitlement,
            BigDecimal tolerancePct,
            BigDecimal toleranceThreshold,
            BigDecimal peak,
            BigDecimal rawExcess,
            BigDecimal packSize,
            BigDecimal billedPacks,
            BigDecimal billedUnits,
            BigDecimal unitRate,
            BigDecimal licenceAmount,
            BigDecimal backdatingAmount,
            BigDecimal carryForwardShortfall,
            BigDecimal amount,
            String currency,
            UUID parentAssessmentId,
            String correctionApprovalRef,
            BigDecimal deltaAmount,
            String traceDigest,
            String assessedBy,
            Instant assessedAt,
            UUID closedPeriodExistingAssessmentId,
            BigDecimal closedPeriodExistingAmount,
            String closedPeriodExistingSnapshotDigest) {
    }

    public record AssessA4SnapshotCommand(
            BigDecimal entitlement,
            String currency,
            LocalDate assessmentDate,
            List<PolicyFieldOverride> policyLayers,
            Boolean newContractTerms) {

        public boolean isNewContractTerms() {
            return newContractTerms == null || newContractTerms;
        }
    }

    public record AuthorizedCorrectionCommand(
            UUID correctedSnapshotId,
            String correctionApprovalRef,
            String approverActor,
            BigDecimal entitlement,
            String currency,
            LocalDate assessmentDate,
            List<PolicyFieldOverride> policyLayers,
            Boolean newContractTerms) {

        public boolean isNewContractTerms() {
            return newContractTerms == null || newContractTerms;
        }
    }
}
