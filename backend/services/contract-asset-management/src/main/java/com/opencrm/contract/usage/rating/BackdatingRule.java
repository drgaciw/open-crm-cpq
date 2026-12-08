package com.opencrm.contract.usage.rating;

/**
 * DRG-569 / DEC-016 backdating and arrears rules for capacity true-up charges ({@code NONE} default).
 * {@link #FROM_FIRST_EXCEEDANCE} and {@link #FROM_WINDOW_START} compute exact single-round maintenance arrears.
 */
public enum BackdatingRule {
    NONE,
    EFFECTIVE_DATE,
    PERIOD_START,
    FROM_FIRST_EXCEEDANCE,
    FROM_WINDOW_START
}
