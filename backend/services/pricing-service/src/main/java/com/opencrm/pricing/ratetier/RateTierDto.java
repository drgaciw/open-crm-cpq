package com.opencrm.pricing.ratetier;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * DTO representing one contiguous usage tier bracket.
 *
 * @param tierOrder  1-based strictly ascending bracket sequence
 * @param lowerBound inclusive lower bound for tier 1 (must be 0), exclusive lower bound for subsequent tiers
 * @param upperBound inclusive upper bound, or {@code null} for an unbounded top tier
 * @param unitRate   per-unit rate (rounded HALF_UP to scale 4)
 * @param flatFee    flat fee for the bracket (rounded HALF_UP to scale 2; defaults to 0.00 when null on create)
 */
public record RateTierDto(
        @NotNull @Min(1) Integer tierOrder,
        @NotNull @DecimalMin("0") BigDecimal lowerBound,
        BigDecimal upperBound,
        @NotNull @DecimalMin("0") BigDecimal unitRate,
        @DecimalMin("0") BigDecimal flatFee) {
}
