package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-464 / BC-08-01 / ADR-026 compensation success reply &amp; domain event: an order was cancelled (or confirmed
 * absent / already cancelled idempotently). Topic: {@code cpq.order.cancelled}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderCancelledEvent(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        String tenantId,
        String orderId,
        String quoteId,
        String state,
        String reason,
        Instant cancelledAt) {
}
