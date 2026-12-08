package com.opencrm.contract.coterm;

/**
 * DRG-554 closed co-termination policy mode vocabulary (agreement merge strictly excluded).
 */
public enum CoTermMode {
    LATEST_END,
    EARLIEST_END,
    NONE,
    ALIGN_TO_AGREEMENT,
    ALIGN_TO_DATE
}
