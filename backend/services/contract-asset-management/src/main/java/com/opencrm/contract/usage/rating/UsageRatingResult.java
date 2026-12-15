package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.util.List;

/** Deterministic period usage rating output produced by {@link UsagePeriodRateCalculator}. */
public record UsageRatingResult(
        BigDecimal totalQuantity,
        int includedRecordCount,
        int excludedLateCount,
        BigDecimal ratedAmount,
        BigDecimal effectiveUnitRate,
        String currencyCode,
        UsageTierModel tierModel,
        String rateScheduleUuid,
        int rateScheduleVersion,
        List<RatedTierSlice> slices,
        String traceDigest,
        String roundingPolicyVersion) {

    /** Backward-compatible 11-argument constructor defaulting {@code roundingPolicyVersion} to {@code v1}. */
    public UsageRatingResult(
            BigDecimal totalQuantity,
            int includedRecordCount,
            int excludedLateCount,
            BigDecimal ratedAmount,
            BigDecimal effectiveUnitRate,
            String currencyCode,
            UsageTierModel tierModel,
            String rateScheduleUuid,
            int rateScheduleVersion,
            List<RatedTierSlice> slices,
            String traceDigest) {
        this(totalQuantity, includedRecordCount, excludedLateCount, ratedAmount, effectiveUnitRate,
                currencyCode, tierModel, rateScheduleUuid, rateScheduleVersion, slices, traceDigest,
                UsagePeriodRateCalculator.DEFAULT_ROUNDING_POLICY_VERSION);
    }
}
