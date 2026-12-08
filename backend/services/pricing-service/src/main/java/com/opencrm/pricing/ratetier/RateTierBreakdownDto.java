package com.opencrm.pricing.ratetier;

import java.math.BigDecimal;

/**
 * Per-tier deterministic rating breakdown line (DRG-337).
 */
public record RateTierBreakdownDto(
        int tierOrder,
        BigDecimal lowerBound,
        BigDecimal upperBound,
        BigDecimal quantityInTier,
        BigDecimal unitRate,
        BigDecimal flatFee,
        BigDecimal tierAmount) {
}
