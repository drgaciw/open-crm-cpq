package com.opencrm.pricing.procedure;

import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.procedure.PricingStage.Output;
import com.opencrm.pricing.procedure.PricingStage.State;
import com.opencrm.pricing.waterfall.WaterfallStepType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The stage implementations. Unit prices are carried at {@link #SCALE} decimals, HALF_UP; currency minor-unit
 * rounding is left to the caller.
 */
final class PricingStages {

    static final int SCALE = 6;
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

    /** The highest threshold the quantity reaches wins. */
    private static Output tierVolume(State state, LineInputs inputs) {
        Optional<VolumeTier> tier = inputs.volumeTiers().stream()
                .filter(candidate -> candidate.fromQuantity() <= inputs.quantity())
                .max(Comparator.comparingInt(VolumeTier::fromQuantity));
        if (tier.isEmpty()) {
            return Output.unchanged(state);
        }
        BigDecimal discount = scaled(state.unitPrice().multiply(tier.get().discountRate()));
        BigDecimal next = state.unitPrice().subtract(discount);
        return new Output(new State(next, state.margin()), List.of(new PriceElement(ProcedureStageType.TIER_VOLUME,
                WaterfallStepType.DISCOUNT, "Volume tier from quantity " + tier.get().fromQuantity(),
                discount.negate(), next, tier.get().tierId(), null)));
    }

    /** Applied one after another on the running price: higher priority first, then ruleId. */
    private static Output adjustments(State state, LineInputs inputs) {
        List<Adjustment> ordered = inputs.adjustments().stream()
                .sorted(Comparator.comparingInt(Adjustment::priority).reversed().thenComparing(Adjustment::ruleId))
                .toList();
        List<PriceElement> elements = new ArrayList<>();
        BigDecimal running = state.unitPrice();
        for (Adjustment adjustment : ordered) {
            BigDecimal delta = switch (adjustment.kind()) {
                case PERCENT_DISCOUNT -> scaled(running.multiply(adjustment.value())).negate();
                case AMOUNT_DISCOUNT -> scaled(adjustment.value()).negate();
                case PERCENT_SURCHARGE -> scaled(running.multiply(adjustment.value()));
                case AMOUNT_SURCHARGE -> scaled(adjustment.value());
            };
            running = running.add(delta);
            if (running.signum() < 0) {
                throw new IllegalArgumentException(
                        "Adjustment " + adjustment.ruleId() + " takes the unit price below zero");
            }
            WaterfallStepType stepType = switch (adjustment.kind()) {
                case PERCENT_DISCOUNT, AMOUNT_DISCOUNT -> WaterfallStepType.DISCOUNT;
                case PERCENT_SURCHARGE, AMOUNT_SURCHARGE -> WaterfallStepType.SURCHARGE;
            };
            elements.add(new PriceElement(ProcedureStageType.ADJUSTMENTS, stepType,
                    adjustment.ruleName() != null ? adjustment.ruleName() : adjustment.ruleId(),
                    delta, running, adjustment.ruleId(), adjustment.ruleName()));
        }
        return new Output(new State(running, state.margin()), elements);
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
                : new MarginFacts(margin, position(margin, band), band.bandSetVersion());
        return Output.unchanged(new State(state.unitPrice(), facts));
    }

    /** Floor and ceiling themselves count as inside the band. */
    private static BandPosition position(BigDecimal margin, Guidance band) {
        if (margin.compareTo(band.floorPct()) < 0) {
            return BandPosition.BELOW_FLOOR;
        }
        if (margin.compareTo(band.targetPct()) < 0) {
            return BandPosition.BELOW_TARGET;
        }
        return margin.compareTo(band.ceilingPct()) > 0 ? BandPosition.ABOVE_CEILING : BandPosition.WITHIN_BAND;
    }

    private static BigDecimal scaled(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
