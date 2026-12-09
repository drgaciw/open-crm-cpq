package com.opencrm.approval.domain;

import java.util.List;

/**
 * {@code GetVerdict} plus {@code ExplainPolicyBreach} for one quote version.
 */
public record QuotePolicyDecision(
        PolicyVerdict verdict,
        List<PolicyBreach> breaches,
        List<Long> appliedPolicyIds,
        List<PolicyBreach> waivedBreaches) {

    public QuotePolicyDecision(
            PolicyVerdict verdict,
            List<PolicyBreach> breaches,
            List<Long> appliedPolicyIds) {
        this(verdict, breaches, appliedPolicyIds, List.of());
    }

    public QuotePolicyDecision {
        breaches = breaches == null ? List.of() : List.copyOf(breaches);
        appliedPolicyIds = appliedPolicyIds == null ? List.of() : List.copyOf(appliedPolicyIds);
        waivedBreaches = waivedBreaches == null ? List.of() : List.copyOf(waivedBreaches);
    }

    /** Each breached threshold, with the quote's actual value and the policy limit. */
    public List<PolicyBreach> explainPolicyBreaches() {
        return breaches;
    }

    /** DRG-1011: a policy exception waives the breach for routing but never replaces a second approver. */
    public boolean requiresSecondApprover() {
        return !waivedBreaches.isEmpty();
    }
}
