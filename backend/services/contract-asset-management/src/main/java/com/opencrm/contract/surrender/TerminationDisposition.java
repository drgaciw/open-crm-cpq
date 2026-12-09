package com.opencrm.contract.surrender;

/**
 * DRG-574 termination disposition carried alongside wire {@code ActionCode.TERMINATE}.
 */
public enum TerminationDisposition {
    ORDINARY_TERMINATE,
    PERPETUAL_SURRENDER
}
