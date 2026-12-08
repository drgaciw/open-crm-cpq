package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
        String traceDigest,
        OverageRateMode overageRateMode,
        BigDecimal overageMultiplier,
        BigDecimal licenceAmount,
        BigDecimal excessCoreMonths,
        BigDecimal backdatingAmount,
        BigDecimal carryForwardShortfall) {

    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    public CapacityTrueUpResult {
        if (overageRateMode == null) {
            overageRateMode = OverageRateMode.CONTRACTED;
        }
    }

    /**
     * Backward-compatible 17-argument constructor preserving Wave 09/10 callers with
     * {@link OverageRateMode#CONTRACTED}, {@code licenceAmount = trueUpAmount}, and zero arrears/shortfall.
     */
    public CapacityTrueUpResult(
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
        this(
                outcome,
                winningScope,
                winningPolicyId,
                winningPolicyVersion,
                aggregation,
                measuredUsage,
                contractedEntitlement,
                toleranceThreshold,
                rawExceedance,
                roundedOverageUnits,
                packSize,
                overageUnitRate,
                trueUpAmount,
                currencyCode,
                backdatingRule,
                trueDownRule,
                traceDigest,
                OverageRateMode.CONTRACTED,
                null,
                trueUpAmount == null ? ZERO_AMOUNT : trueUpAmount,
                ZERO_QTY,
                ZERO_AMOUNT,
                ZERO_QTY);
    }
}
