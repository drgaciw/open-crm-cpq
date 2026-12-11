package com.opencrm.order.fulfillment;

import java.time.Instant;
import java.util.UUID;

/** Persisted per-line fulfillment orchestrator state in {@code orders.fulfillment_requests} (DRG-466). */
public record FulfillmentRequest(
        UUID id,
        String tenantId,
        UUID orderId,
        UUID orderLineId,
        FulfillmentSagaState lineState,
        FulfillmentStep currentStep,
        Instant pnrCrossedAt,
        String failureReason,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
    public boolean pnrCrossed() {
        return pnrCrossedAt != null;
    }
}
