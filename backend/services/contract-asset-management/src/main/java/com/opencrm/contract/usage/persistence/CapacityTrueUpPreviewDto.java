package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.OverageRateMode;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Read-only dry-run preview DTO for {@code POST /api/v1/contracts/usage-rating/true-up/preview}
 * (DRG-569 OQ9 / DEC-016 Decision 5). Produces deterministic trace output with zero database writes.
 */
public record CapacityTrueUpPreviewDto(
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
        OverageRateMode overageRateMode,
        BigDecimal overageUnitRate,
        BigDecimal overageMultiplier,
        BigDecimal licenceAmount,
        BackdatingRule backdatingRule,
        BigDecimal excessCoreMonths,
        BigDecimal backdatingAmount,
        TrueDownRule trueDownRule,
        BigDecimal carryForwardShortfall,
        BigDecimal trueUpAmount,
        boolean snapshotFrozen,
        String traceDigest,
        UUID snapshotId,
        String snapshotContentHash) {
}
