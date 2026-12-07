package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * DRG-464 / BC-08-01 / ADR-026 command: instruct {@code order-service} to submit an order for an accepted quote.
 * Topic: {@code cpq.order.command.submit}. Replies: {@code cpq.order.submitted} / {@code cpq.order.submission.rejected}.
 *
 * <p>Carries ADR-026 D-03 envelope fields ({@code commandId}, {@code sagaId}, {@code stepId}, {@code attempt},
 * {@code deadline}) alongside the self-contained quote snapshot so {@code order-service} performs zero synchronous
 * calls back to {@code quote-service} (ADR-017, ADR-024 D-04).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SubmitOrderCommand(
        String commandId,
        String sagaId,
        String stepId,
        Integer attempt,
        Instant deadline,
        String tenantId,
        String quoteId,
        String customerId,
        String currencyCode,
        BigDecimal totalAmount,
        List<OrderLineInput> lineItems) {

    /** One self-contained order line mapped 1:1 from {@link QuoteAcceptedEvent.LineItemSnapshot}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderLineInput(
            String sourceLineUuid,
            String productExternalId,
            String productName,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal netAmount) {
    }
}
