package com.opencrm.order.domain;

import java.time.Instant;

/**
 * Persisted business-key cancellation fence in {@code orders.order_cancellation_fences} (DRG-1018).
 *
 * <p>Prevents a delayed {@code SubmitOrder} command from creating a zombie {@code SUBMITTED} order after a
 * {@code CancelOrder} compensation has already acknowledged cancellation for the same source key.
 */
public record OrderCancellationFence(
        OrderSourceType sourceType,
        String sourceId,
        int sourceAmendmentNo,
        String tenantId,
        String commandId,
        String sagaId,
        String reason,
        Instant cancelledAt
) {
}
