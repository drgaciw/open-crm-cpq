package com.opencrm.contract.usage.rating;

/**
 * DRG-569 5-rung capacity true-up policy precedence hierarchy.
 * Declaration order is strict precedence order: {@code CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT}.
 */
public enum TrueUpPolicyScope {
    CLAUSE,
    LINE,
    AGREEMENT,
    ACCOUNT,
    DEFAULT
}
