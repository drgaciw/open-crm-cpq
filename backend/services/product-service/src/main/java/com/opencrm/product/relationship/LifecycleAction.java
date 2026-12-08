package com.opencrm.product.relationship;

/**
 * DRG-576 lifecycle actions governed by {@link ProductEligibility}.
 */
public enum LifecycleAction {
    RENEW,
    AMEND,
    UPGRADE,
    DOWNGRADE,
    SWAP,
    CANCEL,
    CONVERT
}
