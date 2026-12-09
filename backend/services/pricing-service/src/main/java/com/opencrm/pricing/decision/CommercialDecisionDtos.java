package com.opencrm.pricing.decision;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * DRG-612 DTOs for commercial decision confirmation, lookup, and digest verification.
 *
 * <p>Caller tenant and actor identity are never carried in request bodies; they are derived exclusively
 * from the verified JWT token.</p>
 */
public final class CommercialDecisionDtos {

    private CommercialDecisionDtos() {
    }

    public record ConfirmCommercialDecisionRequest(
            @NotBlank String idempotencyKey,
            @NotBlank String quoteId,
            @NotBlank String quoteLineId,
            @NotBlank String policyId,
            @NotBlank String policyVersion,
            @NotBlank String pricingMode,
            @NotNull Long scheduleRevision,
            @NotBlank String currencyCode,
            @NotNull BigDecimal confirmedUnitPrice,
            @NotNull BigDecimal confirmedExtendedAmount,
            @NotNull Object inputsJson,
            @NotNull Object outputsJson,
            @NotNull Object explanationsJson,
            Boolean previewOnly,
            Integer retentionDays
    ) {
    }

    public record CommercialDecisionSnapshotDto(
            UUID id,
            String tenantId,
            String idempotencyKey,
            String quoteId,
            String quoteLineId,
            String policyId,
            String policyVersion,
            String pricingMode,
            long scheduleRevision,
            String currencyCode,
            BigDecimal confirmedUnitPrice,
            BigDecimal confirmedExtendedAmount,
            String inputsJson,
            String outputsJson,
            String explanationsJson,
            String snapshotDigest,
            String actorId,
            Instant confirmedAt,
            Instant retentionUntil,
            boolean idempotentReplay
    ) {
    }

    public record DigestVerificationDto(
            UUID id,
            String tenantId,
            boolean digestValid,
            String snapshotDigest,
            String recomputedDigest
    ) {
    }
}
