package com.opencrm.contract.usage.ingestion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageRecordRepository extends JpaRepository<UsageRecord, UUID> {

    Optional<UsageRecord> findByTenantIdAndIdempotencyKey(UUID tenantId, String idempotencyKey);

    List<UsageRecord> findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
            UUID tenantId,
            String subscriptionId,
            String metricCode,
            Instant periodStart,
            Instant periodEnd);

    List<UsageRecord> findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc(
            UUID tenantId,
            String subscriptionId);

    List<UsageRecord> findByTenantIdAndSubscriptionIdAndMetricCodeOrderByWindowStartAscIdAsc(
            UUID tenantId,
            String subscriptionId,
            String metricCode);

    List<UsageRecord> findByTenantIdAndSubscriptionIdAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
            UUID tenantId,
            String subscriptionId,
            Instant periodStart,
            Instant periodEnd);
}
