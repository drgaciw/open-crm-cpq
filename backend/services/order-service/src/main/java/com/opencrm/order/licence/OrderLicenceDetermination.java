package com.opencrm.order.licence;

import java.time.Instant;
import java.util.UUID;

/**
 * Tenant-scoped export licence determination record persisted in {@code orders.order_licence_determinations}
 * (DRG-495 / BC-15-03).
 */
public record OrderLicenceDetermination(
        UUID id,
        String tenantId,
        UUID orderId,
        UUID sagaId,
        String destinationCountry,
        String classificationCode,
        String eccn,
        LicenceDeterminationStatus status,
        String matchedRuleCode,
        String licenceType,
        String authority,
        String explanation,
        String licenceReference,
        String clearedBy,
        Instant determinedAt,
        Instant clearedAt) {
}
