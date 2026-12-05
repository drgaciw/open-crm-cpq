package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-310 / BC-20-02. RecordDecision persisted a who/what/why DecisionRecord for one commercial decision.
 * Topic: {@code cpq.audit.decision.recorded}. Publisher: approval-routing, which hosts the decision ledger until
 * BC-20 has its own service (pending owner confirmation,
 * docs/renewals-amendments/prereq/delegated-drg-310-decisions-2026-12-05.md).
 *
 * <p>{@code correlationId} is the source event's correlation id, so every decision on a quote can be joined to the
 * rest of that quote's event chain. {@code quoteVersion} is text because approval routing stamps it as text.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DecisionRecordedEvent(
        String decisionId,
        String decisionType,
        String verdict,
        String quoteId,
        String quoteVersion,
        String tenantId,
        Long approvalRequestId,
        String approverId,
        String rationale,
        Thresholds thresholds,
        String correlationId,
        String sourceEventType,
        String sourceEventId,
        Instant decidedAt,
        Instant recordedAt) {

    /**
     * The limits and figures the decision was taken against, as routed. Amounts are plain decimal strings so their
     * scale survives the wire.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Thresholds(
            String approvalTier,
            String approvalType,
            String requestedDiscount,
            String marginDelta,
            String currencyCode,
            String breachTypes,
            Long matrixId,
            Integer matrixVersion,
            Integer routingStep,
            String pricingFingerprint,
            Integer governingPeriod) {
    }
}
