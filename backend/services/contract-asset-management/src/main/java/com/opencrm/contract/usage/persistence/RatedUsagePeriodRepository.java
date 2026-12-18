package com.opencrm.contract.usage.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
