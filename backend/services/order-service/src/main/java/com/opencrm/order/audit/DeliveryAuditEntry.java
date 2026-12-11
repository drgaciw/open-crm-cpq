package com.opencrm.order.audit;

import java.time.Instant;
import java.util.UUID;

/** Immutable delivery audit entry stored in {@code orders.delivery_audit_entries} (DRG-468). */
public record DeliveryAuditEntry(
        UUID id,
        String tenantId,
        UUID orderId,
        UUID orderLineId,
        DeliveryMilestone milestone,
        String actorId,
        String evidenceHash,
        String detail,
        Instant recordedAt
) {
}
