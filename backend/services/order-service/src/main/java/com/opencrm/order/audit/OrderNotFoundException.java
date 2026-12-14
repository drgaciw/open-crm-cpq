package com.opencrm.order.audit;

import java.util.UUID;

/** Raised when an order cannot be found within the caller's tenant scope (DRG-467 / DRG-468). */
public class OrderNotFoundException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -5649231686819235401L;

    private final UUID orderId;

    public OrderNotFoundException(UUID orderId) {
        super("Order not found: " + orderId);
        this.orderId = orderId;
    }

    public UUID orderId() {
        return orderId;
    }
}
