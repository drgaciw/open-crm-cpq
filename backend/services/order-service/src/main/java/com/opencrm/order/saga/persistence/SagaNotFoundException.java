package com.opencrm.order.saga.persistence;

import java.util.UUID;

/**
 * Thrown when a requested saga instance does not exist.
 */
public class SagaNotFoundException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -3341267368576522344L;

    public SagaNotFoundException(UUID sagaId) {
        super("Saga not found: " + sagaId);
    }
}
