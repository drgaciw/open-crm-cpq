package com.opencrm.contract.obligation;

/**
 * DRG-463 / BC-07-06. Nothing moves an obligation to {@code BREACHED} yet: who declares a breach, and when, is an
 * open owner decision (docs/plans/drg-463-obligation-breach-decision-brief.md).
 */
public enum ObligationStatus {
    OPEN,
    FULFILLED,
    BREACHED
}
