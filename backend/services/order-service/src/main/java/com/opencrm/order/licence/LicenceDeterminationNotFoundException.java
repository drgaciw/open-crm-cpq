package com.opencrm.order.licence;

import java.util.UUID;

/**
 * Thrown when no export licence determination exists for the requested order in the caller's tenant
 * (same 404 for unknown and foreign-tenant order ids).
 */
public class LicenceDeterminationNotFoundException extends RuntimeException {

    private final UUID orderId;

    public LicenceDeterminationNotFoundException(UUID orderId) {
        super("Licence determination not found for order " + orderId);
        this.orderId = orderId;
    }

    public UUID orderId() {
        return orderId;
    }
}
