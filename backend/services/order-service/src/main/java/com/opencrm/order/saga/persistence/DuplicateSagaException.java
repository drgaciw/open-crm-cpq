package com.opencrm.order.saga.persistence;

/**
 * Thrown when inserting a duplicate {@code (saga_type, correlation_id)} violates the unique constraint.
 */
public class DuplicateSagaException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -6167536406368960668L;

    public DuplicateSagaException(String sagaType, String correlationId, Throwable cause) {
        super("Duplicate saga for type=" + sagaType + " correlationId=" + correlationId, cause);
    }
}
