package com.opencrm.contract.usage.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MeterDefinitionRepository extends JpaRepository<MeterDefinition, UUID> {

    Optional<MeterDefinition> findByTenantIdAndMetricCode(UUID tenantId, String metricCode);

    List<MeterDefinition> findByTenantIdOrderByMetricCodeAsc(UUID tenantId);
}
