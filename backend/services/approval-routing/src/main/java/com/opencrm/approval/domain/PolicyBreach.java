package com.opencrm.approval.domain;

/**
 * One threshold a quote version does not satisfy. {@link #actual} and {@link #limit} are the values
 * {@code ExplainPolicyBreach} reports. {@code "unmeasured"} means the quote version did not carry the fact.
 */
public record PolicyBreach(
        Long policyId,
        Integer policyVersion,
        ThresholdType thresholdType,
        String actual,
        String limit,
        BreachEffect effect,
        String reasonCode,
        String periodId) {

    /** Backward-compatible 7-argument constructor for quote-level breaches without a period identifier. */
    public PolicyBreach(
            Long policyId,
            Integer policyVersion,
            ThresholdType thresholdType,
            String actual,
            String limit,
            BreachEffect effect,
            String reasonCode) {
        this(policyId, policyVersion, thresholdType, actual, limit, effect, reasonCode, null);
    }
}
