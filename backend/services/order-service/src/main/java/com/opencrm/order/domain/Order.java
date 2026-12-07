package com.opencrm.order.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Authoritative {@code Order} aggregate row persisted in {@code orders.orders} (DRG-464 / ADR-024).
 */
public record Order(
        UUID id,
        String tenantId,
        OrderSourceType sourceType,
        String sourceId,
        int sourceAmendmentNo,
        String customerId,
        String currencyCode,
        BigDecimal totalAmount,
        OrderState state,
        OrderHoldReason holdReason,
        OrderState preHoldState,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Instant cancelledAt,
        String cancelReason) {
}
