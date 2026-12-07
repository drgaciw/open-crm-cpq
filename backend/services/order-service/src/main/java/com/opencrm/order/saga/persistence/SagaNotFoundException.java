package com.opencrm.order.saga.persistence;

import java.util.UUID;

/**
 * Thrown when a requested saga instance does not exist.
 */
public class SagaNotFoundException extends RuntimeException {

    public SagaNotFoundException(UUID sagaId) {
        super("Saga not found: " + sagaId);
    }
}
