package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Immutable capacity true-up policy candidate at one scope rung in {@link TrueUpPolicyScope}.
 *
 * <p>All 5 Wave 11 / DEC-016 fields after {@code trueDownRule} are nullable for Jackson backward
 * compatibility with 10-field payloads: the compact constructor normalizes {@code null}
 * {@code overageRateMode} to {@link OverageRateMode#CONTRACTED} and {@code null}
 * {@code wholeUnitRounding} to {@link Boolean#TRUE} ({@code OQ8-A}).
 */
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
        TrueDownRule trueDownRule,
        OverageRateMode overageRateMode,
        BigDecimal overageMultiplier,
        BigDecimal listUnitRate,
        BigDecimal annualMaintenanceRate,
        Boolean wholeUnitRounding) {

    public static final int DEFAULT_MEASUREMENT_WINDOW_MONTHS = 9;
    private static final BigDecimal DEFAULT_TOLERANCE_PCT = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal DEFAULT_PACK_SIZE = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);

    public TrueUpPolicyRule {
        if (overageRateMode == null) {
            overageRateMode = OverageRateMode.CONTRACTED;
        }
        if (wholeUnitRounding == null) {
            wholeUnitRounding = Boolean.TRUE;
        }
    }

    /**
     * Backward-compatible 10-argument constructor preserving Wave 09/10 callers with
     * {@link OverageRateMode#CONTRACTED}, no multiplier/list/maintenance overrides, and
     * {@code wholeUnitRounding = Boolean.TRUE}.
     */
    public TrueUpPolicyRule(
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
        this(
                policyId,
                policyVersion,
                scope,
                aggregation,
                measurementWindowMonths,
                tolerancePct,
                packSize,
                overageUnitRate,
                backdatingRule,
                trueDownRule,
                OverageRateMode.CONTRACTED,
                null,
                null,
                null,
                Boolean.TRUE);
    }

    /**
     * Owner-signed-off DRG-569 / DEC-013 / DEC-016 baseline defaults:
     * {@code DEFAULT}, {@code PEAK}, {@code 9} months, {@code 0.0000} tolerance, pack size {@code 1},
     * {@code BackdatingRule.NONE}, {@code TrueDownRule.NEVER}, {@link OverageRateMode#CONTRACTED},
     * {@code wholeUnitRounding = true}.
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
                TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED,
                null,
                null,
                null,
                Boolean.TRUE);
    }
}
