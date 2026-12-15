package com.opencrm.product.launchreadiness;

/**
 * Append-only verdict states recorded in {@code product.launch_readiness_verdicts} (DRG-1064).
 */
public enum ReadinessVerdictStatus {
    APPROVED,
    REJECTED,
    INVALIDATED
}
