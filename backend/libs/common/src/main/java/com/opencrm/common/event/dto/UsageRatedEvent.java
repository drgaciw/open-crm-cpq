package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-471 / BC-09-03. Period usage was deterministically rated against a pinned {@code RateTier} schedule.
 * Topic: {@code cpq.contract.usage.rated}.
 *
 * <p>Published-language contract only (ADR-011): staged as {@code Status.RESERVED} in Wave 08 and promoted to
 * {@code Status.PUBLISHED} in Wave 10 alongside contract-asset-management's single outbox emitter. Carries the
 * billing period dates, aggregated quantity, rated amount, pinned rate-schedule provenance, and deterministic
 * SHA-256 {@code traceDigest}, omitting null optional fields from serialized JSON.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UsageRatedEvent(
        String eventType,
        Integer eventVersion,
        String ratedUsageId,
        String tenantId,
        String subscriptionId,
        String contractId,
        String metricCode,
        LocalDate billingPeriodStart,
        LocalDate billingPeriodEnd,
        BigDecimal totalQuantity,
        BigDecimal ratedAmount,
        String currencyCode,
        String tierModel,
        String rateScheduleUuid,
        Integer rateScheduleVersion,
        String traceDigest,
        Instant ratedAt) {
}
