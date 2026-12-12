package com.opencrm.order.licence;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when export licence determination matches a tenant rule requiring a licence
 * before fulfillment can proceed (DRG-495 / BC-15-03 / ADR-027 D-06).
 */
public record LicenseRequiredEvent(
        UUID orderId,
        UUID sagaId,
        String tenantId,
        String matchedRuleCode,
        String licenceType,
        String authority,
        String explanation,
        Instant occurredAt) {
}
