package com.opencrm.order.saga.persistence;

import java.util.UUID;

/**
 * Thrown when a caller or reply attempts to access or mutate a saga belonging to another tenant.
 */
public class SagaTenantMismatchException extends RuntimeException {

    private final UUID sagaId;

    public SagaTenantMismatchException(UUID sagaId) {
        super("Tenant mismatch for saga " + sagaId);
        this.sagaId = sagaId;
    }

    public UUID getSagaId() {
        return sagaId;
    }
}
