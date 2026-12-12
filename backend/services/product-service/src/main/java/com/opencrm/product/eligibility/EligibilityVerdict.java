package com.opencrm.product.eligibility;

/**
 * DRG-422 (A1.1..A1.2) explicit fail-closed catalog scoped eligibility verdict.
 * Absent, stale, or unconfigured scope rules never default to {@link #ELIGIBLE}.
 */
public enum EligibilityVerdict {
    ELIGIBLE,
    INELIGIBLE,
    UNDETERMINED
}
