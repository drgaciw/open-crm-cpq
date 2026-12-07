package com.opencrm.order.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One {@code OrderLine} row mapped 1:1 from {@code QuoteAccepted.lineItems} in {@code orders.order_lines}
 * (DRG-464 / ADR-024 D-01/D-04).
 */
public record OrderLine(
        UUID id,
        UUID orderId,
        String tenantId,
        int lineNo,
        String sourceLineUuid,
        String productExternalId,
        String productName,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal netAmount,
        OrderLineState state,
        long version,
        Instant createdAt,
        Instant updatedAt) {
}
