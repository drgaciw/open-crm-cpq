package com.opencrm.pricing.procedure;

import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Everything the stages may read for one line, resolved before execution. Immutable: stages never look anything
 * up, so the same inputs always produce the same result.
 *
 * @param contractedUnitPrice       negotiated price, null when the account has none (DRG-436 supplies it)
 * @param unitCost                  cost basis per unit, null when unknown
 * @param guidance                  guidance band for the line, null when none applies
 * @param contractedApplicationMode DRG-1027 FINAL vs explicit BASE (null preserves legacy stackable callers)
 * @param allowedAdjustments        DRG-1027 enumerated adjustment rule IDs / stage names allowed under BASE
 */
public record LineInputs(
        String productExternalId,
        int quantity,
        BigDecimal listUnitPrice,
        BigDecimal contractedUnitPrice,
        List<VolumeTier> volumeTiers,
        List<Adjustment> adjustments,
        BigDecimal unitCost,
        Guidance guidance,
        ContractedPriceApplicationMode contractedApplicationMode,
        List<String> allowedAdjustments) {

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
        allowedAdjustments = allowedAdjustments == null ? List.of() : List.copyOf(allowedAdjustments);
        if (volumeTiers.stream().map(volumeTier -> volumeTier.fromQuantity()).distinct().count() != volumeTiers.size()) {
            throw new IllegalArgumentException("volume tiers must have distinct fromQuantity values");
        }
        if (adjustments.stream().map(item -> item.ruleId()).distinct().count() != adjustments.size()) {
            throw new IllegalArgumentException("adjustments must have distinct ruleId values");
        }
    }

    /** Backward-compatible 8-arg constructor preserving legacy callers without explicit FINAL/BASE mode. */
    public LineInputs(
            String productExternalId,
            int quantity,
            BigDecimal listUnitPrice,
            BigDecimal contractedUnitPrice,
            List<VolumeTier> volumeTiers,
            List<Adjustment> adjustments,
            BigDecimal unitCost,
            Guidance guidance) {
        this(productExternalId, quantity, listUnitPrice, contractedUnitPrice, volumeTiers, adjustments,
                unitCost, guidance, null, List.of());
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

    /**
     * A discount, surcharge, or list-reset adjustment. Percent values are fractions (0.10 = 10%); amounts are per unit.
     * Optional {@code exclusivityGroup} enforces A8 single-winner selection (best commercial price, tie broken by lexical ruleId).
     */
    public record Adjustment(
            String ruleId,
            String ruleName,
            Kind kind,
            BigDecimal value,
            int priority,
            String exclusivityGroup) {

        public enum Kind { PERCENT_DISCOUNT, AMOUNT_DISCOUNT, PERCENT_SURCHARGE, AMOUNT_SURCHARGE, RESET_TO_LIST }

        public Adjustment {
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(value, "value");
            if (value.signum() < 0 || (kind == Kind.PERCENT_DISCOUNT && value.compareTo(BigDecimal.ONE) > 0)) {
                throw new IllegalArgumentException("adjustment value out of range for " + kind);
            }
            exclusivityGroup = (exclusivityGroup == null || exclusivityGroup.isBlank()) ? null : exclusivityGroup.trim();
        }

        /** Backward-compatible 5-arg constructor without exclusivityGroup. */
        public Adjustment(String ruleId, String ruleName, Kind kind, BigDecimal value, int priority) {
            this(ruleId, ruleName, kind, value, priority, null);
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
