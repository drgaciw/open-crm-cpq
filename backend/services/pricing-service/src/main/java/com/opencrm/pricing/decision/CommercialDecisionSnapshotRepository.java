package com.opencrm.pricing.decision;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Append-only repository for {@link CommercialDecisionSnapshot}.
 */
public interface CommercialDecisionSnapshotRepository extends JpaRepository<CommercialDecisionSnapshot, UUID> {

    Optional<CommercialDecisionSnapshot> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    Optional<CommercialDecisionSnapshot> findByIdAndTenantId(UUID id, String tenantId);
}
