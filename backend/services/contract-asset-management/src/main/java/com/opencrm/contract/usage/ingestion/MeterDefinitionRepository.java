package com.opencrm.contract.usage.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MeterDefinitionRepository extends JpaRepository<MeterDefinition, UUID> {

    Optional<MeterDefinition> findByTenantIdAndMetricCode(UUID tenantId, String metricCode);

    List<MeterDefinition> findByTenantIdOrderByMetricCodeAsc(UUID tenantId);
}
