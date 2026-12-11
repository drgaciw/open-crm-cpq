package com.opencrm.order.fulfillment;

import com.opencrm.order.saga.model.StepClass;

import java.time.Instant;
import java.util.UUID;

/** Append-only step execution/compensation log entry in {@code orders.fulfillment_step_log} (DRG-466). */
public record FulfillmentStepLogEntry(
        UUID id,
        String tenantId,
        UUID fulfillmentRequestId,
        FulfillmentStep step,
        StepClass stepClass,
        Direction direction,
        Outcome outcome,
        int attempt,
        String detail,
        Instant recordedAt
) {
    public enum Direction {
        FORWARD,
        COMPENSATION
    }

    public enum Outcome {
        DISPATCHED,
        SUCCEEDED,
        FAILED,
        COMPENSATED,
        NO_OP
    }
}
