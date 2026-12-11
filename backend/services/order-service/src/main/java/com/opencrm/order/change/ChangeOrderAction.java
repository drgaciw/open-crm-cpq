package com.opencrm.order.change;

/** Closed set of post-PNR change order actions (DRG-467 / ADR-024 D-07). */
public enum ChangeOrderAction {
    ADD,
    MODIFY,
    RENEW,
    CANCEL,
    SUSPEND,
    RESUME
}
