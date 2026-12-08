package com.opencrm.contract.usage.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface CapacityTrueUpAssessmentRepository extends JpaRepository<CapacityTrueUpAssessment, UUID> {

    List<CapacityTrueUpAssessment> findByTenantIdAndSubscriptionIdAndMetricCodeOrderByAssessmentDateDescAssessedAtDesc(
            UUID tenantId,
            String subscriptionId,
            String metricCode);

    List<CapacityTrueUpAssessment> findByTenantIdAndSubscriptionIdOrderByAssessmentDateDescAssessedAtDesc(
            UUID tenantId,
            String subscriptionId);
}
