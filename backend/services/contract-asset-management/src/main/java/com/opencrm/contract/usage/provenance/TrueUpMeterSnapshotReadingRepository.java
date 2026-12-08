package com.opencrm.contract.usage.provenance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TrueUpMeterSnapshotReadingRepository extends JpaRepository<TrueUpMeterSnapshotReading, UUID> {

    List<TrueUpMeterSnapshotReading> findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(UUID tenantId, UUID snapshotId);

    List<TrueUpMeterSnapshotReading> findByTenantIdAndUsageRecordId(UUID tenantId, UUID usageRecordId);
}
