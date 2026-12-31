package com.opencrm.contract.usage.provenance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MeterReadingDisputeRepository extends JpaRepository<MeterReadingDispute, UUID> {

    List<MeterReadingDispute> findByTenantIdAndUsageRecordIdOrderByOpenedAtAscIdAsc(UUID tenantId, UUID usageRecordId);

    List<MeterReadingDispute> findByTenantIdAndSnapshotIdOrderByOpenedAtAscIdAsc(UUID tenantId, UUID snapshotId);
}
