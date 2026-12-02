package com.opencrm.pricing.procedure;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Everything the stages may read for one line, resolved before execution. Immutable: stages never look anything
 * up, so the same inputs always produce the same result.
 *
 * @param contractedUnitPrice negotiated price, null when the account has none (DRG-436 supplies it)
 * @param unitCost            cost basis per unit, null when unknown
 * @param guidance            guidance band for the line, null when none applies
 */
public record LineInputs(
        String productExternalId,
        int quantity,
        BigDecimal listUnitPrice,
        BigDecimal contractedUnitPrice,
        List<VolumeTier> volumeTiers,
        List<Adjustment> adjustments,
        BigDecimal unitCost,
        Guidance guidance) {

    public LineInputs {
        Objects.requireNonNull(listUnitPrice, "listUnitPrice");
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity must be at least 1");
        }
        requireNonNegative(listUnitPrice, "listUnitPrice");
        requireNonNegative(contractedUnitPrice, "contractedUnitPrice");
        requireNonNegative(unitCost, "unitCost");
        volumeTiers = volumeTiers == null ? List.of() : List.copyOf(volumeTiers);
        adjustments = adjustments == null ? List.of() : List.copyOf(adjustments);
        if (volumeTiers.stream().map(VolumeTier::fromQuantity).distinct().count() != volumeTiers.size()) {
            throw new IllegalArgumentException("volume tiers must have distinct fromQuantity values");
        }
        if (adjustments.stream().map(Adjustment::ruleId).distinct().count() != adjustments.size()) {
            throw new IllegalArgumentException("adjustments must have distinct ruleId values");
        }
    }

    private static void requireNonNegative(BigDecimal value, String name) {
        if (value != null && value.signum() < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }

    /** Threshold tier: from {@code fromQuantity} (inclusive) the whole line gets {@code discountRate}. */
    public record VolumeTier(String tierId, int fromQuantity, BigDecimal discountRate) {
        public VolumeTier {
            Objects.requireNonNull(tierId, "tierId");
            Objects.requireNonNull(discountRate, "discountRate");
            if (fromQuantity < 1 || discountRate.signum() < 0 || discountRate.compareTo(BigDecimal.ONE) > 0) {
                throw new IllegalArgumentException("tier needs fromQuantity >= 1 and discountRate in [0, 1]");
            }
        }
    }

    /** A discount or surcharge. Percent values are fractions (0.10 = 10%); amounts are per unit. */
    public record Adjustment(String ruleId, String ruleName, Kind kind, BigDecimal value, int priority) {
        public enum Kind { PERCENT_DISCOUNT, AMOUNT_DISCOUNT, PERCENT_SURCHARGE, AMOUNT_SURCHARGE }

        public Adjustment {
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(value, "value");
            if (value.signum() < 0 || (kind == Kind.PERCENT_DISCOUNT && value.compareTo(BigDecimal.ONE) > 0)) {
                throw new IllegalArgumentException("adjustment value out of range for " + kind);
            }
        }
    }

    /** Margin band as fractions, with the band set version it came from. */
    public record Guidance(BigDecimal floorPct, BigDecimal targetPct, BigDecimal ceilingPct, String bandSetVersion) {
        public Guidance {
            Objects.requireNonNull(floorPct, "floorPct");
            Objects.requireNonNull(targetPct, "targetPct");
            Objects.requireNonNull(ceilingPct, "ceilingPct");
            if (floorPct.compareTo(targetPct) > 0 || targetPct.compareTo(ceilingPct) > 0) {
                throw new IllegalArgumentException("guidance must satisfy floor <= target <= ceiling");
            }
        }
    }
}
