package com.opencrm.ai.enrichment;

/**
 * Retryable runtime exception raised when one or more fact-ledger writes fail due to a transient
 * downstream error (5xx, 408/429, or network/IO failure). Allows {@code AgentTaskDispatcher} to back off,
 * retry, or park the durable {@code agent_task} instead of silently marking it {@code COMPLETED} (Codex #3).
 */
public class RetryableFactWriteException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 1408501840707475154L;

    private final int transientFailureCount;
    private final int terminalRejectionCount;
    private final int factsProposed;

    public RetryableFactWriteException(
            String message,
            int transientFailureCount,
            int terminalRejectionCount,
            int factsProposed) {
        super(message);
        this.transientFailureCount = transientFailureCount;
        this.terminalRejectionCount = terminalRejectionCount;
        this.factsProposed = factsProposed;
    }

    public int transientFailureCount() {
        return transientFailureCount;
    }

    public int terminalRejectionCount() {
        return terminalRejectionCount;
    }

    public int factsProposed() {
        return factsProposed;
    }
}
