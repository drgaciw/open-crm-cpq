package com.opencrm.product.launchreadiness;

/**
 * Mandatory/optional check outcome states for channel/market launch readiness (DRG-1064).
 */
public enum ReadinessCheckStatus {
    PASS,
    FAIL,
    MISSING,
    STALE,
    JUSTIFIED_NOT_APPLICABLE
}
