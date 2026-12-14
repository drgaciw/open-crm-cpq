package com.opencrm.order.saga.persistence;

import java.util.UUID;

/**
 * Thrown when an optimistic-locking {@code UPDATE ... WHERE id = ? AND version = ?} affects zero rows (ADR-025 D-03).
 */
public class SagaOptimisticLockException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -8033555623588000862L;

    private final UUID sagaId;
    private final long expectedVersion;

    public SagaOptimisticLockException(UUID sagaId, long expectedVersion) {
        super("Optimistic lock conflict updating saga " + sagaId + " at expected version " + expectedVersion);
        this.sagaId = sagaId;
        this.expectedVersion = expectedVersion;
    }

    public UUID getSagaId() {
        return sagaId;
    }

    public long getExpectedVersion() {
        return expectedVersion;
    }
}
