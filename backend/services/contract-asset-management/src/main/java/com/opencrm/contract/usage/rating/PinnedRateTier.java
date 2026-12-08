package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;

/** Immutable pinned rate-tier bracket handed off from quoting ({@code DRG-337} -> {@code DRG-471}). */
public record PinnedRateTier(
        int tierOrder,
        BigDecimal lowerBound,
        BigDecimal upperBound,
        BigDecimal unitRate,
        BigDecimal flatFee) {
}
