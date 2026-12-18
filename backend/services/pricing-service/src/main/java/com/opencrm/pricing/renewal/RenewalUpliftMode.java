package com.opencrm.pricing.renewal;

/**
 * Mode names from the uplift ADR. This slice handles {@link #UPLIFT_PCT}, {@link #SAME},
 * and {@link #START_FROM_SCRATCH}. {@link #LIST}, {@link #UPLIFT_AMT}, {@link #OVERRIDE},
 * and {@link #RENEGOTIATE} stay unpriced.
 */
public enum RenewalUpliftMode {
    SAME,
    LIST,
    UPLIFT_PCT,
    UPLIFT_AMT,
    OVERRIDE,
    RENEGOTIATE,
    START_FROM_SCRATCH
}
