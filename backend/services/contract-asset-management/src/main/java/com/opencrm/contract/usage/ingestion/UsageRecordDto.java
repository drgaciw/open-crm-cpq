package com.opencrm.contract.usage.ingestion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO for an ingested usage record (DRG-470 / BC-09-02).
 */
public record UsageRecordDto(
        UUID id,
        UUID tenantId,
        String idempotencyKey,
        String payloadDigest,
        String subscriptionId,
        String contractId,
        String metricCode,
        BigDecimal quantity,
        String unitOfMeasure,
        Instant windowStart,
        Instant windowEnd,
        Instant ingestedAt,
        boolean lateArrival,
        String sourceSystem,
        String sourceReference,
        boolean replayed) {
}
