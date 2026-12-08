package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Immutable capacity true-up policy candidate at one scope rung in {@link TrueUpPolicyScope}. */
public record TrueUpPolicyRule(
        UUID policyId,
        int policyVersion,
        TrueUpPolicyScope scope,
        MeasurementAggregation aggregation,
        int measurementWindowMonths,
        BigDecimal tolerancePct,
        BigDecimal packSize,
        BigDecimal overageUnitRate,
        BackdatingRule backdatingRule,
        TrueDownRule trueDownRule) {

    public static final int DEFAULT_MEASUREMENT_WINDOW_MONTHS = 9;
    private static final BigDecimal DEFAULT_TOLERANCE_PCT = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal DEFAULT_PACK_SIZE = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);

    /**
     * Owner-signed-off DRG-569 / DEC-013 baseline defaults:
     * {@code DEFAULT}, {@code PEAK}, {@code 9} months, {@code 0.0000} tolerance, pack size {@code 1},
     * {@code BackdatingRule.NONE}, {@code TrueDownRule.NEVER}.
     */
    public static TrueUpPolicyRule defaults(BigDecimal overageUnitRate) {
        BigDecimal normalizedRate = overageUnitRate == null
                ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
                : overageUnitRate.setScale(4, RoundingMode.HALF_UP);
        return new TrueUpPolicyRule(
                null,
                1,
                TrueUpPolicyScope.DEFAULT,
                MeasurementAggregation.PEAK,
                DEFAULT_MEASUREMENT_WINDOW_MONTHS,
                DEFAULT_TOLERANCE_PCT,
                DEFAULT_PACK_SIZE,
                normalizedRate,
                BackdatingRule.NONE,
                TrueDownRule.NEVER);
    }
}
