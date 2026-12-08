package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;

/** One rated tier breakdown row produced by {@link UsagePeriodRateCalculator}. */
public record RatedTierSlice(
        int tierOrder,
        BigDecimal lowerBound,
        BigDecimal upperBound,
        BigDecimal quantityInTier,
        BigDecimal unitRate,
        BigDecimal flatFee,
        BigDecimal tierAmount) {
}
