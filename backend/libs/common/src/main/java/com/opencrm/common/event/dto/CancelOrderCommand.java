package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-464 / BC-08-01 / ADR-026 compensation command: instruct {@code order-service} to cancel an order.
 * Topic: {@code cpq.order.command.cancel}. Replies: {@code cpq.order.cancelled} / {@code cpq.order.cancellation.rejected}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CancelOrderCommand(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        Instant deadline,
        String tenantId,
        String quoteId,
        String orderId,
        String reason) {
}
