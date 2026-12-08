package com.opencrm.contract.usage.provenance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TrueUpMeterSnapshotRepository extends JpaRepository<TrueUpMeterSnapshot, UUID> {

    Optional<TrueUpMeterSnapshot> findByIdAndTenantId(UUID id, UUID tenantId);
}
