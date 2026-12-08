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
        String traceDigest) {
}
