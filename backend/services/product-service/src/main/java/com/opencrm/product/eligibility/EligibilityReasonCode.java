package com.opencrm.product.eligibility;

/**
 * Authorized reason codes for DRG-422 (A1.1..A1.2) scoped catalog eligibility evaluation and re-evaluation.
 */
public final class EligibilityReasonCode {

    public static final String ELIGIBLE = "ELIGIBLE";
    public static final String ACCOUNT_RESTRICTED = "ACCOUNT_RESTRICTED";
    public static final String REGION_RESTRICTED = "REGION_RESTRICTED";
    public static final String SEGMENT_RESTRICTED = "SEGMENT_RESTRICTED";
    public static final String CHANNEL_RESTRICTED = "CHANNEL_RESTRICTED";
    public static final String INTENT_RESTRICTED = "INTENT_RESTRICTED";
    public static final String RELEASE_MISMATCH = "RELEASE_MISMATCH";
    public static final String RULE_STALE_OR_MISSING = "RULE_STALE_OR_MISSING";
    public static final String PRODUCT_NOT_SELLABLE = "PRODUCT_NOT_SELLABLE";
    public static final String ELIGIBILITY_ASSIGNMENT_CHANGED = "ELIGIBILITY_ASSIGNMENT_CHANGED";

    private EligibilityReasonCode() {
    }
}
