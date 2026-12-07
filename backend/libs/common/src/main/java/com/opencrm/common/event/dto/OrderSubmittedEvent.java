package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * DRG-464 / BC-08-01 / ADR-026 success reply &amp; domain event: an {@code Order} reached {@code SUBMITTED} with its
 * 1:1 {@code OrderLine} rows persisted. Topic: {@code cpq.order.submitted}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderSubmittedEvent(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        String tenantId,
        String orderId,
        String sourceType,
        String sourceId,
        Integer sourceAmendmentNo,
        String customerId,
        String currencyCode,
        BigDecimal totalAmount,
        String state,
        Integer lineCount,
        Instant submittedAt) {
}
