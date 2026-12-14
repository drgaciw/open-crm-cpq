package com.opencrm.order.persistence;

import java.util.UUID;

/** Raised when an optimistic-locked update on {@code orders.orders} observes a stale {@code version}. */
public class OrderOptimisticLockException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 6036886872695203216L;

    public OrderOptimisticLockException(UUID orderId, long expectedVersion) {
        super("Concurrent update detected for order " + orderId + " at version " + expectedVersion);
    }
}
