package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-464 / BC-08-01 / ADR-026 rejection reply: {@code SubmitOrder} was rejected (e.g. invalid command or cross-tenant
 * mismatch). Topic: {@code cpq.order.submission.rejected}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderSubmissionRejectedEvent(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        String tenantId,
        String quoteId,
        String orderId,
        String reasonCode,
        String reasonMessage,
        Boolean retryable,
        Instant rejectedAt) {
}
