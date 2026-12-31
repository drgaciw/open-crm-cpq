package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.OverageRateMode;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for a persisted {@link CapacityTrueUpAssessment} (DRG-569).
 */
public record CapacityTrueUpAssessmentDto(
        UUID id,
        UUID tenantId,
        String subscriptionId,
        String contractId,
        String metricCode,
        String currencyCode,
        LocalDate assessmentDate,
        TrueUpOutcome outcome,
        TrueUpPolicyScope winningScope,
        UUID winningPolicyId,
        Integer winningPolicyVersion,
        MeasurementAggregation aggregation,
        BigDecimal measuredUsage,
        BigDecimal contractedEntitlement,
        BigDecimal toleranceThreshold,
        BigDecimal rawExceedance,
        BigDecimal roundedOverageUnits,
        BigDecimal packSize,
        BigDecimal overageUnitRate,
        BigDecimal trueUpAmount,
        BackdatingRule backdatingRule,
        TrueDownRule trueDownRule,
        boolean snapshotFrozen,
        String traceDigest,
        String auditEntryHash,
        Instant assessedAt,
        String assessedBy,
        OverageRateMode overageRateMode,
        BigDecimal overageMultiplier,
        BigDecimal licenceAmount,
        BigDecimal excessCoreMonths,
        BigDecimal backdatingAmount,
        BigDecimal carryForwardShortfall,
        UUID snapshotId,
        String snapshotContentHash,
        UUID parentAssessmentId,
        String correctionApprovalRef,
        BigDecimal deltaAmount) {
}
