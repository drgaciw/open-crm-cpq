package com.opencrm.order.fulfillment;

import java.util.UUID;

/** Optimistic lock failure when updating {@code orders.fulfillment_requests} (DRG-466). */
public class FulfillmentOptimisticLockException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 3419614436029387279L;

    private final UUID fulfillmentRequestId;
    private final long expectedVersion;

    public FulfillmentOptimisticLockException(UUID fulfillmentRequestId, long expectedVersion) {
        super("Optimistic lock conflict updating fulfillment request " + fulfillmentRequestId
                + " at expected version " + expectedVersion);
        this.fulfillmentRequestId = fulfillmentRequestId;
        this.expectedVersion = expectedVersion;
    }

    public UUID fulfillmentRequestId() {
        return fulfillmentRequestId;
    }

    public long expectedVersion() {
        return expectedVersion;
    }
}
