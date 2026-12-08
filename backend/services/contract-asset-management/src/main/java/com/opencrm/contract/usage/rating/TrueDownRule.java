package com.opencrm.contract.usage.rating;

/** DRG-569 true-down policy rules ({@code NEVER} default — zero negative credits when under entitlement). */
public enum TrueDownRule {
    NEVER,
    AT_RENEWAL,
    ALLOWED
}
