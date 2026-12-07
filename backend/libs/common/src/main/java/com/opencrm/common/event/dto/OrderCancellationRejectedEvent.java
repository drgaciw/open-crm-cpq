package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-464 / BC-08-01 / ADR-026 compensation rejection reply: {@code CancelOrder} was rejected (e.g. order already
 * {@code FULFILLED} or cross-tenant mismatch). Topic: {@code cpq.order.cancellation.rejected}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderCancellationRejectedEvent(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        String tenantId,
        String orderId,
        String quoteId,
        String reasonCode,
        String reasonMessage,
        Boolean retryable,
        Instant rejectedAt) {
}
