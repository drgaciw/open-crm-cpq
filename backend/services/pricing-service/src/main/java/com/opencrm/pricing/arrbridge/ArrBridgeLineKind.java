package com.opencrm.pricing.arrbridge;

/**
 * DRG-575 line charge classification for ARR bridge annualization eligibility (A8).
 *
 * <p>Only {@link #RECURRING} lines contribute to ARR bridge components; {@link #ONE_TIME},
 * {@link #CREDIT}, and {@link #FEE} lines are excluded (0.00 across all 6 components).</p>
 */
public enum ArrBridgeLineKind {
    RECURRING,
    ONE_TIME,
    CREDIT,
    FEE
}
