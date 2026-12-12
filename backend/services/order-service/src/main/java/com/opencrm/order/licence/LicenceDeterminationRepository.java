package com.opencrm.order.licence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence contract for tenant-scoped export licence rules and per-order determinations (DRG-495).
 */
public interface LicenceDeterminationRepository {

    /** Active rules for {@code tenantId} ordered deterministically by {@code priority ASC, ruleCode ASC}. */
    List<LicenceRule> findActiveRules(String tenantId);

    LicenceRule saveRule(LicenceRule rule);

    OrderLicenceDetermination upsertDetermination(OrderLicenceDetermination determination);

    Optional<OrderLicenceDetermination> findByTenantAndOrderId(String tenantId, UUID orderId);

    OrderLicenceDetermination markCleared(
            String tenantId,
            UUID orderId,
            String licenceReference,
            String clearedBy,
            Instant clearedAt);
}
