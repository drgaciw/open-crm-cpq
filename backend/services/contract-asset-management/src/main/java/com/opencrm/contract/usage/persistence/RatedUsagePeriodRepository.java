package com.opencrm.contract.usage.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RatedUsagePeriodRepository extends JpaRepository<RatedUsagePeriod, UUID> {

    Optional<RatedUsagePeriod> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<RatedUsagePeriod> findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
            UUID tenantId,
            String subscriptionId,
            String metricCode,
            LocalDate billingPeriodStart,
            LocalDate billingPeriodEnd);

    List<RatedUsagePeriod> findByTenantIdAndSubscriptionIdAndMetricCodeOrderByBillingPeriodStartAscIdAsc(
            UUID tenantId,
            String subscriptionId,
            String metricCode);

    List<RatedUsagePeriod> findByTenantIdAndSubscriptionIdOrderByBillingPeriodStartAscIdAsc(
            UUID tenantId,
            String subscriptionId);
}
