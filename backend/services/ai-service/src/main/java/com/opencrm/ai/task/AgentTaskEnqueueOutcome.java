package com.opencrm.ai.task;

import java.util.UUID;

/**
 * DRG-511 (A7.1, A7.2): Typed non-throwing outcome returned by after-commit and saturation-guarded
 * enqueue operations so callers keep their business transaction intact even when the advisory queue is saturated.
 */
public record AgentTaskEnqueueOutcome(
        Status status,
        AgentTask task,
        UUID saturationAuditId,
        String reason) {

    public enum Status {
        ENQUEUED,
        DEDUPLICATED,
        DEFERRED_AFTER_COMMIT,
        DROPPED_SATURATION
    }

    public static AgentTaskEnqueueOutcome enqueued(AgentTask task) {
        return new AgentTaskEnqueueOutcome(Status.ENQUEUED, task, null, null);
    }

    public static AgentTaskEnqueueOutcome deduplicated(AgentTask existing) {
        return new AgentTaskEnqueueOutcome(Status.DEDUPLICATED, existing, null, "DUPLICATE_UNFINISHED_TASK");
    }

    public static AgentTaskEnqueueOutcome deferredAfterCommit() {
        return new AgentTaskEnqueueOutcome(Status.DEFERRED_AFTER_COMMIT, null, null, null);
    }

    public static AgentTaskEnqueueOutcome droppedSaturation(UUID saturationAuditId, String reason) {
        return new AgentTaskEnqueueOutcome(Status.DROPPED_SATURATION, null, saturationAuditId, reason);
    }
}
