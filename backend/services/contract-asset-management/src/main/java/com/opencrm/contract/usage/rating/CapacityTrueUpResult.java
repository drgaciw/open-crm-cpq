package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.util.UUID;

/** Deterministic capacity true-up assessment result produced by {@link CapacityTrueUpPolicyCalculator}. */
public record CapacityTrueUpResult(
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
        String currencyCode,
        BackdatingRule backdatingRule,
        TrueDownRule trueDownRule,
        String traceDigest) {
}
