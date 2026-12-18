package com.opencrm.approval.pooling;

import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.service.ApprovalMatrixResolver.ResolvedRoute;
import com.opencrm.approval.service.ApprovalMatrixResolver.ResolvedStep;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.opencrm.approval.domain.QuoteApprovalTier.*;

/** DRG-1087. Only BC-04 maps the server's line reasons to quote approval requirements. */
public final class PoolApprovalRouting {
    private static final List<QuoteApprovalTier> RANK = List.of(DEAL_DESK, SALES_VP, CFO);
    private static final Set<String> INFORMATIONAL = Set.of(
            "NO_CONTRACT", "CONTRACT_SUPERSEDES_LIST", "BOOK_SUPERSEDES_CATALOG", "EROSION_NOT_APPLICABLE",
            "DISCRETIONARY_NOT_APPLICABLE", "INCOMPATIBLE_UNIT", "FINAL", "QUALIFIER_ONLY", "BELOW_TIER",
            "TIER_NOT_PERMITTED");
    private static final Set<String> DESK = Set.of("AGREEMENT_REVIEW", "DISCOUNT_CEILING",
            "MARGIN_COST_MISSING", "MARGIN_GUIDANCE_BREACH");
    private static final Decision BLOCKED = new Decision(PolicyVerdict.BLOCKED, List.of());

    private PoolApprovalRouting() {}

    /** Pricing state/tier represent other controls already applied before pool governance. */
    public record Facts(String pricingState, String pricingTier, List<String> reasons) {}
    /** Distinct ascending tiers. Only the highest is projected on the quote. */
    public record Decision(PolicyVerdict verdict, List<QuoteApprovalTier> requiredTiers) {}

    public static Decision evaluate(Facts facts) {
        if (facts == null || facts.reasons() == null || facts.reasons().isEmpty()) return BLOCKED;
        Set<QuoteApprovalTier> required = new LinkedHashSet<>();
        if ("PENDING".equals(facts.pricingState())) {
            QuoteApprovalTier existing = switch (facts.pricingTier()) {
                case "MANAGER", "DEAL_DESK" -> DEAL_DESK;
                case "DIRECTOR", "VP_SALES", "SALES_VP" -> SALES_VP;
                case "CFO" -> CFO;
                case null, default -> null;
            };
            if (existing == null) return BLOCKED;
            required.add(existing);
        } else if (!"APPROVED".equals(facts.pricingState()) || facts.pricingTier() != null) {
            return BLOCKED;
        }
        for (String reason : facts.reasons()) {
            if (reason == null) return BLOCKED;
            if (DESK.contains(reason)) required.add(DEAL_DESK);
            else if (!INFORMATIONAL.contains(reason)) return BLOCKED;
        }
        return new Decision(required.isEmpty() ? PolicyVerdict.PASS : PolicyVerdict.REQUIRES_APPROVAL,
                RANK.stream().filter(required::contains).toList());
    }

    /** Keep configured steps intact. Each additional role must approve once, even on a policy PASS. */
    public static ResolvedRoute union(ResolvedRoute route, Decision decision, Facts facts) {
        List<QuoteApprovalTier> missing = new ArrayList<>(decision.requiredTiers());
        missing.removeAll(route.requiredTiers());
        if (missing.isEmpty()) return route;

        List<ResolvedStep> steps = new ArrayList<>(route.steps());
        int order = steps.isEmpty() ? 1 : Math.addExact(steps.getLast().order(), 1);
        Set<String> reasons = new LinkedHashSet<>();
        if (facts.pricingTier() != null) reasons.add("PRICING_APPROVAL");
        facts.reasons().stream().filter(DESK::contains).forEach(reasons::add);
        steps.add(new ResolvedStep(order, missing.size() == 1 ? MatrixStepMode.SERIAL : MatrixStepMode.PARALLEL,
                List.copyOf(missing), List.copyOf(reasons)));
        return new ResolvedRoute(route.matrixId(), route.matrixVersion(), List.copyOf(steps));
    }
}
