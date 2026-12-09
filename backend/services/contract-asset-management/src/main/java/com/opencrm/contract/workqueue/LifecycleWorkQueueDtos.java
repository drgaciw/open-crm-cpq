package com.opencrm.contract.workqueue;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-597 DTOs for the shared {@code /api/v1/lifecycle-changes} work queues and
 * side-table queue assignment updates.
 */
public final class LifecycleWorkQueueDtos {

    private LifecycleWorkQueueDtos() {
    }

    public record WorkQueueItemDto(
            UUID documentId,
            UUID lifecycleChangeId,
            UUID contractId,
            String intent,
            String status,
            String ownerActorId,
            String assigneeActorId,
            LocalDate dueOn
    ) {
    }

    public record WorkQueueListResponse(
            WorkQueuePreset queue,
            boolean includeTerminal,
            boolean copiedTable,
            List<WorkQueueItemDto> items
    ) {
    }

    public record UpdateQueueAssignmentRequest(
            String assigneeId,
            LocalDate dueOn,
            String reason
    ) {
    }

    public record QueueAssignmentResponse(
            UUID documentId,
            UUID lifecycleChangeId,
            String assigneeActorId,
            LocalDate dueOn,
            boolean copiedTable
    ) {
    }
}
