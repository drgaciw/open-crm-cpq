package com.opencrm.pricing.procedure;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.procedure.PricingStage.Output;
import com.opencrm.pricing.procedure.PricingStage.State;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The stage implementations. Unit prices are carried at {@link #SCALE} decimals, HALF_UP; currency minor-unit
 * rounding is left to the caller.
 */
final class PricingStages {

    static final int SCALE = 6;
    static final String CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN = "CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN";
    private static final int MARGIN_SCALE = 4;

    private PricingStages() {
    }

    static PricingStage of(ProcedureStageType type) {
        return switch (type) {
            case LIST_PRICE -> PricingStages::listPrice;
            case CONTRACTED_PRICE -> PricingStages::contractedPrice;
            case TIER_VOLUME -> PricingStages::tierVolume;
            case ADJUSTMENTS -> PricingStages::adjustments;
            case MARGIN_GUIDANCE -> PricingStages::marginGuidance;
        };
    }

    private static Output listPrice(State state, LineInputs inputs) {
        BigDecimal list = scaled(inputs.listUnitPrice());
        return new Output(new State(list, state.margin()), List.of(new PriceElement(ProcedureStageType.LIST_PRICE,
                WaterfallStepType.LIST_PRICE, "List price", list, list, null, null)));
    }

    /** A contracted price replaces the running price. */
    private static Output contractedPrice(State state, LineInputs inputs) {
        if (inputs.contractedUnitPrice() == null) {
            return Output.unchanged(state);
        }
        BigDecimal contracted = scaled(inputs.contractedUnitPrice());
        return new Output(new State(contracted, state.margin()), List.of(new PriceElement(
                ProcedureStageType.CONTRACTED_PRICE, WaterfallStepType.BASE_PRICE, "Contracted price",
                contracted.subtract(state.unitPrice()), contracted, null, null)));
    }

    /**
     * The highest threshold the quantity reaches wins.
     * Under DRG-1027: suppressed when contracted price is FINAL; permitted under explicit BASE only when
     * {@code TIER_VOLUME} or the matching {@code tierId} is enumerated in {@code allowedAdjustments}.
     */
    private static Output tierVolume(State state, LineInputs inputs) {
        Optional<VolumeTier> tier = inputs.volumeTiers().stream()
                .filter(candidate -> candidate.fromQuantity() <= inputs.quantity())
                .max(Comparator.comparingInt((VolumeTier volumeTier) -> volumeTier.fromQuantity()));
        if (tier.isEmpty()) {
            return Output.unchanged(state);
        }
        if (inputs.contractedUnitPrice() != null && inputs.contractedApplicationMode() != null) {
            if (inputs.contractedApplicationMode() == ContractedPriceApplicationMode.FINAL) {
                return Output.unchanged(state);
            }
            if (inputs.contractedApplicationMode() == ContractedPriceApplicationMode.BASE) {
                Set<String> allowed = normalizedAllowedSet(inputs.allowedAdjustments());
                boolean permitted = allowed.contains("TIER_VOLUME")
                        || allowed.contains(tier.get().tierId().toUpperCase(Locale.ROOT));
                if (!permitted) {
                    return Output.unchanged(state);
                }
            }
        }
        BigDecimal discount = scaled(state.unitPrice().multiply(tier.get().discountRate()));
        BigDecimal next = state.unitPrice().subtract(discount);
        return new Output(new State(next, state.margin()), List.of(new PriceElement(ProcedureStageType.TIER_VOLUME,
                WaterfallStepType.DISCOUNT, "Volume tier from quantity " + tier.get().fromQuantity(),
                discount.negate(), next, tier.get().tierId(), null)));
    }

    /**
     * Applied one after another on the running price: higher priority first, then lexical {@code ruleId}.
     * Enforces DRG-1027 FINAL/BASE restrictions (rejecting any reset-to-list on FINAL) and DRG-1030 A8
     * exclusivity groups (one winner per exclusivityGroup: best commercial price, tie broken by lexical ruleId).
     */
    private static Output adjustments(State state, LineInputs inputs) {
        ContractedPriceApplicationMode mode = inputs.contractedUnitPrice() != null
                ? inputs.contractedApplicationMode()
                : null;
        Set<String> allowed = normalizedAllowedSet(inputs.allowedAdjustments());

        List<Adjustment> ordered = inputs.adjustments().stream()
                .sorted(Comparator.comparingInt((Adjustment item) -> item.priority()).reversed().thenComparing(item -> item.ruleId()))
                .toList();

        List<Adjustment> permitted = new ArrayList<>();
        for (Adjustment adjustment : ordered) {
            if (mode == ContractedPriceApplicationMode.FINAL) {
                if (adjustment.kind() == Adjustment.Kind.RESET_TO_LIST) {
                    throw new BusinessException(
                            "Rule " + adjustment.ruleId() + " cannot reset a FINAL contracted price back to list",
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN);
                }
                if (adjustment.kind() == Adjustment.Kind.PERCENT_DISCOUNT
                        || adjustment.kind() == Adjustment.Kind.AMOUNT_DISCOUNT) {
                    continue;
                }
            } else if (mode == ContractedPriceApplicationMode.BASE) {
                boolean explicitlyAllowed = allowed.contains("ADJUSTMENTS")
                        || allowed.contains(adjustment.ruleId().toUpperCase(Locale.ROOT))
                        || allowed.contains(adjustment.kind().name())
                        || (adjustment.ruleName() != null
                                && allowed.contains(adjustment.ruleName().trim().toUpperCase(Locale.ROOT)));
                if (!explicitlyAllowed) {
                    continue;
                }
            }
            permitted.add(adjustment);
        }

        // Preserve execution slot order while collapsing each exclusivityGroup to its single winner at first occurrence.
        Map<String, List<Adjustment>> grouped = new LinkedHashMap<>();
        for (Adjustment adj : permitted) {
            if (adj.exclusivityGroup() != null) {
                grouped.computeIfAbsent(adj.exclusivityGroup(), _ -> new ArrayList<>()).add(adj);
            }
        }

        List<PriceElement> elements = new ArrayList<>();
        BigDecimal running = state.unitPrice();
        Set<String> processedGroups = new java.util.HashSet<>();

        for (Adjustment candidate : permitted) {
            Adjustment effective;
            if (candidate.exclusivityGroup() != null) {
                if (!processedGroups.add(candidate.exclusivityGroup())) {
                    continue;
                }
                effective = selectExclusivityWinner(running, inputs.listUnitPrice(), grouped.get(candidate.exclusivityGroup()));
            } else {
                effective = candidate;
            }
            BigDecimal delta = computeDelta(running, inputs.listUnitPrice(), effective);
            running = running.add(delta);
            if (running.signum() < 0) {
                throw new IllegalArgumentException(
                        "Adjustment " + effective.ruleId() + " takes the unit price below zero");
            }
            WaterfallStepType stepType = switch (effective.kind()) {
                case PERCENT_DISCOUNT, AMOUNT_DISCOUNT -> WaterfallStepType.DISCOUNT;
                case PERCENT_SURCHARGE, AMOUNT_SURCHARGE -> WaterfallStepType.SURCHARGE;
                case RESET_TO_LIST -> WaterfallStepType.BASE_PRICE;
            };
            elements.add(new PriceElement(ProcedureStageType.ADJUSTMENTS, stepType,
                    effective.ruleName() != null ? effective.ruleName() : effective.ruleId(),
                    delta, running, effective.ruleId(), effective.ruleName()));
        }
        return new Output(new State(running, state.margin()), elements);
    }

    /** Picks the single winner in an exclusivityGroup: lowest resulting unit price, tie broken by lexical ruleId ASC. */
    private static Adjustment selectExclusivityWinner(
            BigDecimal currentUnitPrice, BigDecimal listUnitPrice, List<Adjustment> candidates) {
        Adjustment winner = null;
        BigDecimal bestPrice = null;
        for (Adjustment candidate : candidates) {
            BigDecimal candidatePrice = currentUnitPrice.add(computeDelta(currentUnitPrice, listUnitPrice, candidate));
            if (winner == null
                    || candidatePrice.compareTo(bestPrice) < 0
                    || (candidatePrice.compareTo(bestPrice) == 0
                            && candidate.ruleId().compareTo(winner.ruleId()) < 0)) {
                winner = candidate;
                bestPrice = candidatePrice;
            }
        }
        return winner;
    }

    private static BigDecimal computeDelta(BigDecimal running, BigDecimal listUnitPrice, Adjustment adjustment) {
        return switch (adjustment.kind()) {
            case PERCENT_DISCOUNT -> scaled(running.multiply(adjustment.value())).negate();
            case AMOUNT_DISCOUNT -> scaled(adjustment.value()).negate();
            case PERCENT_SURCHARGE -> scaled(running.multiply(adjustment.value()));
            case AMOUNT_SURCHARGE -> scaled(adjustment.value());
            case RESET_TO_LIST -> scaled(listUnitPrice).subtract(running);
        };
    }

    /** Observes the price; never changes it. No facts without a cost or at a zero price. */
    private static Output marginGuidance(State state, LineInputs inputs) {
        if (inputs.unitCost() == null || state.unitPrice().signum() == 0) {
            return Output.unchanged(state);
        }
        BigDecimal margin = state.unitPrice().subtract(inputs.unitCost())
                .divide(state.unitPrice(), MARGIN_SCALE, RoundingMode.HALF_UP);
        Guidance band = inputs.guidance();
        MarginFacts facts = band == null
                ? new MarginFacts(margin, null, null)
                : new MarginFacts(margin, position(state.unitPrice(), inputs.unitCost(), band), band.bandSetVersion());
        return Output.unchanged(new State(state.unitPrice(), facts));
    }

    /**
     * Exact algebraic boundary check (DRG-1030 A8): checks {@code unitPrice * (1 - threshold) vs unitCost}
     * without rounding grace so e.g. $55 cost at 25% floor strictly fails at $73.33 and passes at $73.34.
     * Floor and ceiling themselves count as inside the band.
     */
    static BandPosition position(BigDecimal unitPrice, BigDecimal unitCost, Guidance band) {
        if (unitPrice.multiply(BigDecimal.ONE.subtract(band.floorPct())).compareTo(unitCost) < 0) {
            return BandPosition.BELOW_FLOOR;
        }
        if (unitPrice.multiply(BigDecimal.ONE.subtract(band.targetPct())).compareTo(unitCost) < 0) {
            return BandPosition.BELOW_TARGET;
        }
        if (unitPrice.multiply(BigDecimal.ONE.subtract(band.ceilingPct())).compareTo(unitCost) > 0) {
            return BandPosition.ABOVE_CEILING;
        }
        return BandPosition.WITHIN_BAND;
    }

    private static Set<String> normalizedAllowedSet(List<String> allowedAdjustments) {
        if (allowedAdjustments == null || allowedAdjustments.isEmpty()) {
            return Set.of();
        }
        return allowedAdjustments.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    private static BigDecimal scaled(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
