package com.opencrm.pricing.procedure;

import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * DRG-1030 / DRG-1023 (A8) pure commercial discount decomposition and independent per-period floor/ceiling evaluator.
 *
 * <ul>
 *   <li>Separates total reduction from list vs discretionary discount on the eligible base, guarding against
 *       non-positive denominators ({@code <= 0}) with explicit non-applicable flags instead of division errors.</li>
 *   <li>Evaluates margin floor/target/ceiling using exact algebraic multiplication (no rounding-up grace, e.g.
 *       $55 cost at 25% floor strictly fails at $73.33 and passes at $73.34).</li>
 *   <li>Evaluates every period independently so a higher-margin period never hides a failing period.</li>
 *   <li>Emits observe-only margin facts with an explicit {@code placeholder-non-authoritative} source label when
 *       running on placeholder margin (ADR-023 D-06), and supports role-filtered cost redaction.</li>
 * </ul>
 */
@Component
public class CommercialDiscountAndFloorEvaluator {

    public static final String PLACEHOLDER_NON_AUTHORITATIVE_LABEL = "placeholder-non-authoritative";
    public static final String COST_BASIS_AUTHORITATIVE_LABEL = "cost-basis";
    private static final String DEAL_DESK = "DEAL_DESK";
    private static final int RATIO_SCALE = 4;

    public DiscountBreakdown computeDiscountBreakdown(
            BigDecimal listUnitPrice,
            BigDecimal eligibleBaseUnitPrice,
            BigDecimal netUnitPrice) {
        Objects.requireNonNull(netUnitPrice, "netUnitPrice");

        BigDecimal totalReductionPct = listUnitPrice != null && listUnitPrice.signum() > 0
                ? listUnitPrice.subtract(netUnitPrice).divide(listUnitPrice, RATIO_SCALE, RoundingMode.HALF_UP)
                : null;
        boolean totalApplicable = totalReductionPct != null;
        String totalReason = totalApplicable ? null : "NON_POSITIVE_LIST_BASE";

        BigDecimal discretionaryPct = eligibleBaseUnitPrice != null && eligibleBaseUnitPrice.signum() > 0
                ? eligibleBaseUnitPrice.subtract(netUnitPrice)
                        .divide(eligibleBaseUnitPrice, RATIO_SCALE, RoundingMode.HALF_UP)
                : null;
        boolean discretionaryApplicable = discretionaryPct != null;
        String discretionaryReason = discretionaryApplicable ? null : "NON_POSITIVE_ELIGIBLE_BASE";

        return new DiscountBreakdown(
                totalApplicable,
                totalReductionPct,
                totalReason,
                discretionaryApplicable,
                discretionaryPct,
                discretionaryReason);
    }

    public PeriodGovernanceOutcome evaluatePeriod(PeriodEvaluationInput input) {
        Objects.requireNonNull(input, "input");
        DiscountBreakdown breakdown = computeDiscountBreakdown(
                input.listUnitPrice(), input.eligibleBaseUnitPrice(), input.netUnitPrice());

        BigDecimal marginPct = null;
        BandPosition bandPosition = null;
        boolean guidanceFloorBreached = false;
        boolean guidanceTargetBreached = false;
        boolean guidanceCeilingBreached = false;

        if (input.unitCost() != null && input.netUnitPrice() != null && input.netUnitPrice().signum() > 0) {
            marginPct = input.netUnitPrice().subtract(input.unitCost())
                    .divide(input.netUnitPrice(), RATIO_SCALE, RoundingMode.HALF_UP);
            if (input.guidanceBand() != null) {
                bandPosition = PricingStages.position(input.netUnitPrice(), input.unitCost(), input.guidanceBand());
                guidanceFloorBreached = bandPosition == BandPosition.BELOW_FLOOR;
                guidanceTargetBreached = bandPosition == BandPosition.BELOW_FLOOR
                        || bandPosition == BandPosition.BELOW_TARGET;
                guidanceCeilingBreached = bandPosition == BandPosition.ABOVE_CEILING;
            }
        }

        boolean absoluteFloorBreached = input.absolutePriceFloor() != null
                && input.netUnitPrice() != null
                && input.netUnitPrice().compareTo(input.absolutePriceFloor()) < 0;
        boolean absoluteCeilingBreached = input.absolutePriceCeiling() != null
                && input.netUnitPrice() != null
                && input.netUnitPrice().compareTo(input.absolutePriceCeiling()) > 0;

        boolean anyBreach = guidanceFloorBreached
                || guidanceCeilingBreached
                || absoluteFloorBreached
                || absoluteCeilingBreached;

        return new PeriodGovernanceOutcome(
                input.periodId(),
                breakdown,
                marginPct,
                bandPosition,
                guidanceFloorBreached,
                guidanceTargetBreached,
                guidanceCeilingBreached,
                absoluteFloorBreached,
                absoluteCeilingBreached,
                anyBreach);
    }

    /** Evaluates every period independently without averaging across periods. */
    public MultiPeriodGovernanceResult evaluatePeriods(List<PeriodEvaluationInput> periods) {
        if (periods == null || periods.isEmpty()) {
            return new MultiPeriodGovernanceResult(false, List.of(), List.of());
        }
        List<PeriodGovernanceOutcome> outcomes = new ArrayList<>(periods.size());
        List<String> breachedIds = new ArrayList<>();
        for (PeriodEvaluationInput period : periods) {
            PeriodGovernanceOutcome outcome = evaluatePeriod(period);
            outcomes.add(outcome);
            if (outcome.anyBreach()) {
                breachedIds.add(outcome.periodId());
            }
        }
        return new MultiPeriodGovernanceResult(!breachedIds.isEmpty(), List.copyOf(outcomes), List.copyOf(breachedIds));
    }

    public record DiscountBreakdown(
            boolean totalReductionApplicable,
            BigDecimal totalReductionFromListPct,
            String totalReductionNonApplicableReason,
            boolean discretionaryApplicable,
            BigDecimal discretionaryDiscountPct,
            String discretionaryNonApplicableReason) {
    }

    public record PeriodEvaluationInput(
            String periodId,
            BigDecimal listUnitPrice,
            BigDecimal eligibleBaseUnitPrice,
            BigDecimal netUnitPrice,
            BigDecimal unitCost,
            Guidance guidanceBand,
            BigDecimal absolutePriceFloor,
            BigDecimal absolutePriceCeiling,
            int quantity) {
    }

    public record PeriodGovernanceOutcome(
            String periodId,
            DiscountBreakdown discountBreakdown,
            BigDecimal marginPct,
            BandPosition bandPosition,
            boolean guidanceFloorBreached,
            boolean guidanceTargetBreached,
            boolean guidanceCeilingBreached,
            boolean absoluteFloorBreached,
            boolean absoluteCeilingBreached,
            boolean anyBreach) {
    }

    /**
     * Builds an observe-only margin fact for BC-04 handoff (DRG-1023 A6.2 / A8).
     *
     * <p>When {@code marginSource} is {@link MarginSource#PLACEHOLDER} (or null), the fact is explicitly labeled
     * {@value #PLACEHOLDER_NON_AUTHORITATIVE_LABEL} with {@code authoritative = false} so downstream approval logic
     * never mistakes placeholder margin for Finance cost-basis evidence. Observe-only facts never authorize a price.
     */
    public ObserveOnlyMarginFact buildObserveOnlyFact(PeriodEvaluationInput input, MarginSource marginSource) {
        Objects.requireNonNull(input, "input");
        PeriodGovernanceOutcome outcome = evaluatePeriod(input);
        MarginSource resolvedSource = marginSource == null ? MarginSource.PLACEHOLDER : marginSource;
        boolean authoritative = resolvedSource == MarginSource.COST_BASIS;
        String sourceLabel = authoritative ? COST_BASIS_AUTHORITATIVE_LABEL : PLACEHOLDER_NON_AUTHORITATIVE_LABEL;
        boolean floorCleared = !outcome.guidanceFloorBreached() && !outcome.absoluteFloorBreached();
        boolean requiresApproval = outcome.anyBreach();
        String requiredApprovalTier = requiresApproval ? DEAL_DESK : null;
        return new ObserveOnlyMarginFact(
                outcome.periodId(),
                resolvedSource,
                sourceLabel,
                authoritative,
                true,
                false,
                outcome.discountBreakdown(),
                outcome.marginPct(),
                outcome.bandPosition(),
                floorCleared,
                requiresApproval,
                requiredApprovalTier,
                false);
    }

    /**
     * Redacts cost-derived margin metrics for callers without cost visibility (DRG-1023 / DRG-972), preserving
     * commercial discount breakdown, approval state, and the non-authoritative placeholder label.
     */
    public ObserveOnlyMarginFact redactCostForRole(ObserveOnlyMarginFact fact, boolean allowCost) {
        Objects.requireNonNull(fact, "fact");
        if (allowCost) {
            return fact;
        }
        return new ObserveOnlyMarginFact(
                fact.periodId(),
                fact.marginSource(),
                fact.marginSourceLabel(),
                fact.authoritative(),
                fact.observeOnly(),
                fact.authorizesPrice(),
                fact.discountBreakdown(),
                null,
                null,
                fact.floorCleared(),
                fact.requiresApproval(),
                fact.requiredApprovalTier(),
                true);
    }

    public record MultiPeriodGovernanceResult(
            boolean anyBreach,
            List<PeriodGovernanceOutcome> periodOutcomes,
            List<String> breachedPeriodIds) {
    }

    public record ObserveOnlyMarginFact(
            String periodId,
            MarginSource marginSource,
            String marginSourceLabel,
            boolean authoritative,
            boolean observeOnly,
            boolean authorizesPrice,
            DiscountBreakdown discountBreakdown,
            BigDecimal marginPct,
            BandPosition bandPosition,
            boolean floorCleared,
            boolean requiresApproval,
            String requiredApprovalTier,
            boolean costRedacted) {
    }
}
