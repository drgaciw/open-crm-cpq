package com.opencrm.order.fulfillment;

import java.util.UUID;

/** Raised when a fulfillment operation targets a line or request belonging to another tenant (DRG-466). */
public class FulfillmentTenantMismatchException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 5455911754117911781L;

    private final UUID targetId;

    public FulfillmentTenantMismatchException(UUID targetId) {
        super("Tenant mismatch accessing fulfillment target " + targetId);
        this.targetId = targetId;
    }

    public UUID targetId() {
        return targetId;
    }
}
