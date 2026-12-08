package com.opencrm.contract.usage.rating;

/** DRG-569 backdating / arrears rules for capacity true-up charges ({@code NONE} default). */
public enum BackdatingRule {
    NONE,
    EFFECTIVE_DATE,
    PERIOD_START
}
