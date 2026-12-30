package com.opencrm.contract.usage.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CapacityTrueUpAssessmentRepository extends JpaRepository<CapacityTrueUpAssessment, UUID> {

    List<CapacityTrueUpAssessment> findByTenantIdAndSubscriptionIdAndMetricCodeOrderByAssessmentDateDescAssessedAtDesc(
            UUID tenantId,
            String subscriptionId,
            String metricCode);

    List<CapacityTrueUpAssessment> findByTenantIdAndSubscriptionIdOrderByAssessmentDateDescAssessedAtDesc(
            UUID tenantId,
            String subscriptionId);

    Optional<CapacityTrueUpAssessment> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<CapacityTrueUpAssessment> findByTenantIdAndSnapshotId(UUID tenantId, UUID snapshotId);
}
