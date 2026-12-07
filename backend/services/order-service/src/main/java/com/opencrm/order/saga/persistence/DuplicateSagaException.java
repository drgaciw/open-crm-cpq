package com.opencrm.order.saga.persistence;

/**
 * Thrown when inserting a duplicate {@code (saga_type, correlation_id)} violates the unique constraint.
 */
public class DuplicateSagaException extends RuntimeException {

    public DuplicateSagaException(String sagaType, String correlationId, Throwable cause) {
        super("Duplicate saga for type=" + sagaType + " correlationId=" + correlationId, cause);
    }
}
