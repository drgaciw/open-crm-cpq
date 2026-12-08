package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * DRG-470 / BC-09-02. An idempotent usage meter reading was ingested for a subscription commitment.
 * Topic: {@code cpq.contract.usage.ingested}.
 *
 * <p>Published-language contract only (ADR-011): staged as {@code Status.RESERVED} in Wave 08 and promoted to
 * {@code Status.PUBLISHED} in Wave 10 alongside contract-asset-management's single outbox emitter. Carries the
 * reading's measurement window ({@code windowStart}, {@code windowEnd}) rather than re-dating late arrivals to
 * {@code ingestedAt}, and omits null optional fields from serialized JSON.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UsageIngestedEvent(
        String eventType,
        Integer eventVersion,
        String usageRecordId,
        String idempotencyKey,
        String tenantId,
        String subscriptionId,
        String contractId,
        String metricCode,
        BigDecimal quantity,
        String unitOfMeasure,
        Instant windowStart,
        Instant windowEnd,
        Instant ingestedAt,
        String sourceSystem) {
}
