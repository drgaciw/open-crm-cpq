package com.opencrm.contract.fulfilment;

/** Lifecycle status for durable {@link FulfillmentRequest} evidence rows (DRG-578). */
public enum FulfillmentRequestStatus {
    PENDING,
    SCHEDULED,
    BLOCKED,
    COMPLETED
}
