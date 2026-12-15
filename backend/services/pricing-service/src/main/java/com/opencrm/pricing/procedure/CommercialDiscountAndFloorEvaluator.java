package com.opencrm.pricing.procedure;

import com.opencrm.pricing.execution.PricingAuditViews;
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
 * DRG-1030 / DRG-1023 (A6.2 / A8) pure commercial discount decomposition and independent per-period guidance,
 * margin-floor, and hard-limit evaluator.
 *
 * <ul>
 *   <li>Separates total reduction from list vs discretionary discount on the eligible base, guarding against
 *       non-positive denominators ({@code <= 0}) with explicit non-applicable flags instead of division errors.</li>
 *   <li>Evaluates margin floor/target/ceiling using exact algebraic multiplication (no rounding-up grace, e.g.
 *       $55 cost at 25% absolute margin minimum strictly fails at $73.33 and clears at $73.34).</li>
 *   <li>Separates per-period guidance band outcomes, absolute margin-floor outcomes, and actual hard limits
 *       ({@link HardLimits}: absolute margin min, absolute price floor/ceiling, max total/discretionary discount).</li>
 *   <li>Missing or placeholder cost NEVER proves a margin floor ({@link MarginFloorStatus#UNPROVEN_PLACEHOLDER} /
 *       {@link MarginFloorStatus#UNPROVEN_MISSING_COST}); placeholder facts are explicitly labeled
 *       {@value #PLACEHOLDER_NON_AUTHORITATIVE_LABEL} and cannot route margin approvals.</li>
 *   <li>Emits observe-only facts while keeping commercial approval authority strictly in BC-04
 *       ({@code approvalAuthorityOwner = "BC-04"}).</li>
 *   <li>Role-based cost redaction derives visibility solely from the trusted security context
 *       ({@link PricingAuditViews#isAdminCaller()}); no caller boolean can authorize cost disclosure.</li>
 * </ul>
 */
@Component
public class CommercialDiscountAndFloorEvaluator {

    public static final String PLACEHOLDER_NON_AUTHORITATIVE_LABEL = "placeholder-non-authoritative";
    public static final String COST_BASIS_AUTHORITATIVE_LABEL = "cost-basis";
    public static final String OBSERVE_ONLY_AUTHORITY = "OBSERVE_ONLY";
    public static final String APPROVAL_AUTHORITY_OWNER = "BC-04";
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

    /**
     * Builds a role-filtered observe-only margin, guidance, and hard-limit fact for BC-04 handoff (DRG-1023 A6.2/A8).
     *
     * <p>Visibility of cost-derived fields is derived exclusively from the trusted security context
     * ({@link PricingAuditViews#isAdminCaller()}); no caller boolean can authorize cost exposure.
     */
    public ObserveOnlyMarginFact buildObserveOnlyFact(
            PeriodEvaluationInput input,
            MarginSource marginSource,
            HardLimits hardLimits) {
        Objects.requireNonNull(input, "input");
        HardLimits limits = mergeHardLimits(input, hardLimits);
        MarginSource resolvedSource = marginSource == null ? MarginSource.PLACEHOLDER : marginSource;
        boolean authoritative = resolvedSource == MarginSource.COST_BASIS;
        String sourceLabel = authoritative ? COST_BASIS_AUTHORITATIVE_LABEL : PLACEHOLDER_NON_AUTHORITATIVE_LABEL;

        DiscountBreakdown breakdown = computeDiscountBreakdown(
                input.listUnitPrice(), input.eligibleBaseUnitPrice(), input.netUnitPrice());

        // 1. Guidance outcome (separate from absolute margin floor and hard limits).
        BigDecimal rawMarginPct = null;
        GuidanceOutcome guidanceOutcome;
        MarginFloorOutcome marginFloorOutcome;
        List<String> bc04Signals = new ArrayList<>();

        boolean hasAuthoritativeCost = authoritative
                && input.unitCost() != null
                && input.netUnitPrice() != null
                && input.netUnitPrice().signum() > 0;

        if (!authoritative) {
            // Placeholder margin is non-authoritative: cannot prove margin floor and cannot route margin approvals.
            guidanceOutcome = new GuidanceOutcome(
                    false,
                    null,
                    false,
                    false,
                    false,
                    input.guidanceBand() == null ? null : input.guidanceBand().bandSetVersion(),
                    "guidance-support-" + PLACEHOLDER_NON_AUTHORITATIVE_LABEL);
            marginFloorOutcome = new MarginFloorOutcome(
                    MarginFloorStatus.UNPROVEN_PLACEHOLDER,
                    false,
                    false,
                    false,
                    "PLACEHOLDER_COST_NON_AUTHORITATIVE");
        } else if (!hasAuthoritativeCost) {
            // Cost-basis mode with missing cost or non-positive net: fail closed — missing cost cannot pass.
            guidanceOutcome = new GuidanceOutcome(
                    false,
                    null,
                    false,
                    false,
                    false,
                    input.guidanceBand() == null ? null : input.guidanceBand().bandSetVersion(),
                    "guidance-support-cost-unavailable");
            marginFloorOutcome = new MarginFloorOutcome(
                    MarginFloorStatus.UNPROVEN_MISSING_COST,
                    false,
                    false,
                    true,
                    "COST_BASIS_UNAVAILABLE");
            bc04Signals.add("COST_BASIS_UNAVAILABLE");
        } else {
            rawMarginPct = input.netUnitPrice().subtract(input.unitCost())
                    .divide(input.netUnitPrice(), RATIO_SCALE, RoundingMode.HALF_UP);

            if (input.guidanceBand() != null) {
                BandPosition pos = PricingStages.position(input.netUnitPrice(), input.unitCost(), input.guidanceBand());
                boolean belowFloor = pos == BandPosition.BELOW_FLOOR;
                boolean belowTarget = pos == BandPosition.BELOW_FLOOR || pos == BandPosition.BELOW_TARGET;
                boolean aboveCeiling = pos == BandPosition.ABOVE_CEILING;
                guidanceOutcome = new GuidanceOutcome(
                        true,
                        pos,
                        belowFloor,
                        belowTarget,
                        aboveCeiling,
                        input.guidanceBand().bandSetVersion(),
                        "guidance-support-cost-basis");
                if (belowFloor) {
                    bc04Signals.add("GUIDANCE_BELOW_FLOOR");
                } else if (aboveCeiling) {
                    bc04Signals.add("GUIDANCE_ABOVE_CEILING");
                }
            } else {
                guidanceOutcome = new GuidanceOutcome(
                        false,
                        null,
                        false,
                        false,
                        false,
                        null,
                        "guidance-band-not-configured");
            }

            if (limits.absoluteMarginMinPct() != null) {
                boolean belowAbsMin = isBelowMarginPct(
                        input.netUnitPrice(), input.unitCost(), limits.absoluteMarginMinPct());
                if (belowAbsMin) {
                    marginFloorOutcome = new MarginFloorOutcome(
                            MarginFloorStatus.BREACHED,
                            true,
                            false,
                            true,
                            "ABSOLUTE_MARGIN_FLOOR_BREACHED");
                    bc04Signals.add("ABSOLUTE_MARGIN_FLOOR_BREACHED");
                } else {
                    marginFloorOutcome = new MarginFloorOutcome(
                            MarginFloorStatus.CLEARED,
                            true,
                            true,
                            false,
                            null);
                }
            } else {
                marginFloorOutcome = new MarginFloorOutcome(
                        MarginFloorStatus.NOT_CONFIGURED,
                        false,
                        false,
                        false,
                        null);
            }
        }

        // 2. Actual hard limits (evaluated independently per period; non-cost limits run even on placeholder).
        boolean absMarginBreached = marginFloorOutcome.status() == MarginFloorStatus.BREACHED;
        boolean absPriceFloorBreached = limits.absolutePriceFloor() != null
                && input.netUnitPrice() != null
                && input.netUnitPrice().compareTo(limits.absolutePriceFloor()) < 0;
        boolean absPriceCeilingBreached = limits.absolutePriceCeiling() != null
                && input.netUnitPrice() != null
                && input.netUnitPrice().compareTo(limits.absolutePriceCeiling()) > 0;
        boolean maxTotalDiscountBreached = limits.maxTotalDiscountPct() != null
                && breakdown.totalReductionApplicable()
                && breakdown.totalReductionFromListPct().compareTo(limits.maxTotalDiscountPct()) > 0;
        boolean maxDiscretionaryDiscountBreached = limits.maxDiscretionaryDiscountPct() != null
                && breakdown.discretionaryApplicable()
                && breakdown.discretionaryDiscountPct().compareTo(limits.maxDiscretionaryDiscountPct()) > 0;

        List<String> hardLimitCodes = new ArrayList<>();
        if (absMarginBreached) {
            hardLimitCodes.add("ABSOLUTE_MARGIN_FLOOR_BREACHED");
        }
        if (absPriceFloorBreached) {
            hardLimitCodes.add("ABSOLUTE_PRICE_FLOOR_BREACHED");
            bc04Signals.add("ABSOLUTE_PRICE_FLOOR_BREACHED");
        }
        if (absPriceCeilingBreached) {
            hardLimitCodes.add("ABSOLUTE_PRICE_CEILING_BREACHED");
            bc04Signals.add("ABSOLUTE_PRICE_CEILING_BREACHED");
        }
        if (maxTotalDiscountBreached) {
            hardLimitCodes.add("MAX_TOTAL_DISCOUNT_BREACHED");
            bc04Signals.add("MAX_TOTAL_DISCOUNT_BREACHED");
        }
        if (maxDiscretionaryDiscountBreached) {
            hardLimitCodes.add("MAX_DISCRETIONARY_DISCOUNT_BREACHED");
            bc04Signals.add("MAX_DISCRETIONARY_DISCOUNT_BREACHED");
        }

        HardLimitOutcome hardLimitOutcome = new HardLimitOutcome(
                !hardLimitCodes.isEmpty(),
                absMarginBreached,
                absPriceFloorBreached,
                absPriceCeilingBreached,
                maxTotalDiscountBreached,
                maxDiscretionaryDiscountBreached,
                List.copyOf(hardLimitCodes));

        ObserveOnlyMarginFact fullFact = new ObserveOnlyMarginFact(
                input.periodId(),
                resolvedSource,
                sourceLabel,
                authoritative,
                true,
                OBSERVE_ONLY_AUTHORITY,
                APPROVAL_AUTHORITY_OWNER,
                false,
                false,
                authoritative && (guidanceOutcome.belowGuidanceFloor()
                        || marginFloorOutcome.breached()
                        || hardLimitOutcome.anyBreached()),
                breakdown,
                rawMarginPct,
                guidanceOutcome,
                marginFloorOutcome,
                hardLimitOutcome,
                List.copyOf(bc04Signals),
                false);

        return redactForCurrentCaller(fullFact);
    }

    /**
     * Evaluates every period independently so a higher-margin period never hides a failing or unproven period
     * (DRG-1023 A8/T18-T19). Redacts cost-derived fields from the trusted security context.
     */
    public MultiPeriodObserveOnlyAssessment buildObserveOnlyMultiPeriodFact(
            List<PeriodEvaluationInput> periods,
            MarginSource marginSource,
            HardLimits hardLimits) {
        if (periods == null || periods.isEmpty()) {
            return new MultiPeriodObserveOnlyAssessment(
                    marginSource == null ? MarginSource.PLACEHOLDER : marginSource,
                    OBSERVE_ONLY_AUTHORITY,
                    APPROVAL_AUTHORITY_OWNER,
                    false,
                    false,
                    false,
                    List.of(),
                    List.of(),
                    !PricingAuditViews.isAdminCaller());
        }
        List<ObserveOnlyMarginFact> assessments = new ArrayList<>(periods.size());
        List<String> failingPeriods = new ArrayList<>();
        boolean anyGuidanceBreach = false;
        boolean anyFloorUnprovenOrBreached = false;
        boolean anyHardLimitBreach = false;
        for (PeriodEvaluationInput period : periods) {
            ObserveOnlyMarginFact fact = buildObserveOnlyFact(period, marginSource, hardLimits);
            assessments.add(fact);
            boolean guidanceBreach = fact.guidanceOutcome() != null
                    && (fact.guidanceOutcome().belowGuidanceFloor() || fact.guidanceOutcome().aboveGuidanceCeiling());
            boolean floorIssue = fact.marginFloorOutcome() != null
                    && (fact.marginFloorOutcome().breached()
                    || fact.marginFloorOutcome().status() == MarginFloorStatus.UNPROVEN_PLACEHOLDER
                    || fact.marginFloorOutcome().status() == MarginFloorStatus.UNPROVEN_MISSING_COST);
            boolean hardBreach = fact.hardLimitOutcome() != null && fact.hardLimitOutcome().anyBreached();
            anyGuidanceBreach |= guidanceBreach;
            anyFloorUnprovenOrBreached |= floorIssue;
            anyHardLimitBreach |= hardBreach;
            if (guidanceBreach || floorIssue || hardBreach) {
                failingPeriods.add(fact.periodId());
            }
        }
        return new MultiPeriodObserveOnlyAssessment(
                marginSource == null ? MarginSource.PLACEHOLDER : marginSource,
                OBSERVE_ONLY_AUTHORITY,
                APPROVAL_AUTHORITY_OWNER,
                anyGuidanceBreach,
                anyFloorUnprovenOrBreached,
                anyHardLimitBreach,
                List.copyOf(failingPeriods),
                List.copyOf(assessments),
                !PricingAuditViews.isAdminCaller());
    }

    /**
     * Redacts cost-derived margin metrics, guidance band positions, and cost-derived signals when the current
     * trusted security-context caller is not {@code Admin}. Never accepts a caller-controlled boolean.
     */
    public ObserveOnlyMarginFact redactForCurrentCaller(ObserveOnlyMarginFact fact) {
        Objects.requireNonNull(fact, "fact");
        if (PricingAuditViews.isAdminCaller()) {
            return fact;
        }
        GuidanceOutcome redactedGuidance = fact.guidanceOutcome() == null
                ? null
                : new GuidanceOutcome(
                        fact.guidanceOutcome().evaluated(),
                        null,
                        false,
                        false,
                        false,
                        fact.guidanceOutcome().bandSetVersion(),
                        fact.authoritative() ? "guidance-support-redacted"
                                : "guidance-support-" + PLACEHOLDER_NON_AUTHORITATIVE_LABEL);
        MarginFloorOutcome redactedFloor = fact.marginFloorOutcome() == null
                ? null
                : new MarginFloorOutcome(
                        fact.marginFloorOutcome().status() == MarginFloorStatus.UNPROVEN_PLACEHOLDER
                                ? MarginFloorStatus.UNPROVEN_PLACEHOLDER
                                : (fact.marginFloorOutcome().cleared() ? MarginFloorStatus.CLEARED
                                : (fact.marginFloorOutcome().status() == MarginFloorStatus.NOT_CONFIGURED
                                        ? MarginFloorStatus.NOT_CONFIGURED
                                        : MarginFloorStatus.BREACHED)),
                        fact.marginFloorOutcome().proven(),
                        fact.marginFloorOutcome().cleared(),
                        fact.marginFloorOutcome().breached(),
                        fact.marginFloorOutcome().breached() ? "POLICY_REVIEW_REQUIRED"
                                : (fact.marginFloorOutcome().status() == MarginFloorStatus.UNPROVEN_PLACEHOLDER
                                        ? "PLACEHOLDER_COST_NON_AUTHORITATIVE" : null));
        List<String> commercialOnlyHardLimits = fact.hardLimitOutcome() == null
                ? List.of()
                : fact.hardLimitOutcome().breachedLimitCodes().stream()
                        .map(code -> "ABSOLUTE_MARGIN_FLOOR_BREACHED".equals(code) ? "POLICY_REVIEW_REQUIRED" : code)
                        .distinct()
                        .toList();
        HardLimitOutcome redactedHardLimits = fact.hardLimitOutcome() == null
                ? null
                : new HardLimitOutcome(
                        fact.hardLimitOutcome().anyBreached(),
                        false,
                        fact.hardLimitOutcome().absolutePriceFloorBreached(),
                        fact.hardLimitOutcome().absolutePriceCeilingBreached(),
                        fact.hardLimitOutcome().maxTotalDiscountBreached(),
                        fact.hardLimitOutcome().maxDiscretionaryDiscountBreached(),
                        commercialOnlyHardLimits);
        List<String> safeSignals = fact.bc04FactSignals().stream()
                .map(PricingAuditViews::sanitizeReasonForNonAdmin)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        return new ObserveOnlyMarginFact(
                fact.periodId(),
                fact.marginSource(),
                fact.marginSourceLabel(),
                fact.authoritative(),
                fact.observeOnly(),
                fact.authorityMode(),
                fact.approvalAuthorityOwner(),
                fact.authorizesPrice(),
                fact.grantsApproval(),
                fact.bc04ReviewSignaled(),
                fact.discountBreakdown(),
                null,
                redactedGuidance,
                redactedFloor,
                redactedHardLimits,
                safeSignals,
                true);
    }

    /** Exact algebraic check: {@code net * (1 - minMarginPct) < cost}, zero rounding-up grace ($73.33 fails $55/25%). */
    public static boolean isBelowMarginPct(BigDecimal netUnitPrice, BigDecimal unitCost, BigDecimal minMarginPct) {
        Objects.requireNonNull(netUnitPrice, "netUnitPrice");
        Objects.requireNonNull(unitCost, "unitCost");
        Objects.requireNonNull(minMarginPct, "minMarginPct");
        BigDecimal requiredCostCeiling = netUnitPrice.multiply(BigDecimal.ONE.subtract(minMarginPct));
        return requiredCostCeiling.compareTo(unitCost) < 0;
    }

    private static HardLimits mergeHardLimits(PeriodEvaluationInput input, HardLimits explicit) {
        HardLimits base = explicit == null ? HardLimits.none() : explicit;
        BigDecimal floor = base.absolutePriceFloor() != null ? base.absolutePriceFloor() : input.absolutePriceFloor();
        BigDecimal ceiling = base.absolutePriceCeiling() != null
                ? base.absolutePriceCeiling() : input.absolutePriceCeiling();
        return new HardLimits(
                base.absoluteMarginMinPct(),
                floor,
                ceiling,
                base.maxTotalDiscountPct(),
                base.maxDiscretionaryDiscountPct());
    }

    public enum MarginFloorStatus {
        CLEARED,
        BREACHED,
        UNPROVEN_PLACEHOLDER,
        UNPROVEN_MISSING_COST,
        NOT_CONFIGURED
    }

    public record HardLimits(
            BigDecimal absoluteMarginMinPct,
            BigDecimal absolutePriceFloor,
            BigDecimal absolutePriceCeiling,
            BigDecimal maxTotalDiscountPct,
            BigDecimal maxDiscretionaryDiscountPct) {
        public static HardLimits none() {
            return new HardLimits(null, null, null, null, null);
        }
    }

    public record GuidanceOutcome(
            boolean evaluated,
            BandPosition bandPosition,
            boolean belowGuidanceFloor,
            boolean belowGuidanceTarget,
            boolean aboveGuidanceCeiling,
            String bandSetVersion,
            String confidenceLabel) {
    }

    public record MarginFloorOutcome(
            MarginFloorStatus status,
            boolean proven,
            boolean cleared,
            boolean breached,
            String failureReasonCode) {
    }

    public record HardLimitOutcome(
            boolean anyBreached,
            boolean absoluteMarginFloorBreached,
            boolean absolutePriceFloorBreached,
            boolean absolutePriceCeilingBreached,
            boolean maxTotalDiscountBreached,
            boolean maxDiscretionaryDiscountBreached,
            List<String> breachedLimitCodes) {
        public HardLimitOutcome {
            breachedLimitCodes = breachedLimitCodes == null ? List.of() : List.copyOf(breachedLimitCodes);
        }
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
            String authorityMode,
            String approvalAuthorityOwner,
            boolean authorizesPrice,
            boolean grantsApproval,
            boolean bc04ReviewSignaled,
            DiscountBreakdown discountBreakdown,
            BigDecimal marginPct,
            GuidanceOutcome guidanceOutcome,
            MarginFloorOutcome marginFloorOutcome,
            HardLimitOutcome hardLimitOutcome,
            List<String> bc04FactSignals,
            boolean costRedacted) {
        public ObserveOnlyMarginFact {
            bc04FactSignals = bc04FactSignals == null ? List.of() : List.copyOf(bc04FactSignals);
        }
    }

    public record MultiPeriodObserveOnlyAssessment(
            MarginSource marginSource,
            String authorityMode,
            String approvalAuthorityOwner,
            boolean anyPeriodGuidanceBreached,
            boolean anyPeriodFloorUnprovenOrBreached,
            boolean anyPeriodHardLimitBreached,
            List<String> failingPeriodIds,
            List<ObserveOnlyMarginFact> periods,
            boolean costRedacted) {
        public MultiPeriodObserveOnlyAssessment {
            failingPeriodIds = failingPeriodIds == null ? List.of() : List.copyOf(failingPeriodIds);
            periods = periods == null ? List.of() : List.copyOf(periods);
        }
    }
}
