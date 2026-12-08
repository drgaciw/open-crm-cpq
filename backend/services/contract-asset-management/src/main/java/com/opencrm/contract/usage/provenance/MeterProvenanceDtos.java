package com.opencrm.contract.usage.provenance;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DRG-570 DTOs for meter reading provenance, attestation, correction, frozen true-up snapshots,
 * and pre-/post-freeze disputes. Zero caller-identity fields on requests (ADR-016 D6).
 */
public final class MeterProvenanceDtos {

    private MeterProvenanceDtos() {
    }

    public record AttestReadingRequest(
            @NotBlank String attestationMethod
    ) {
    }

    public record CorrectReadingRequest(
            @NotBlank String idempotencyKey,
            @NotNull @DecimalMin("0.0000") BigDecimal quantity,
            MeterSourceKind sourceKind,
            String sourceSystem,
            String sourceReference
    ) {
    }

    public record CreateSnapshotRequest(
            @NotNull UUID contractId,
            @NotBlank String subscriptionId,
            @NotBlank String metricCode,
            @NotNull Instant windowStart,
            @NotNull Instant windowEnd,
            @NotBlank String policyVersion,
            List<UUID> usageRecordIds
    ) {
    }

    public record OpenMeterDisputeRequest(
            @NotNull UUID usageRecordId,
            UUID snapshotId,
            @NotBlank String reason
    ) {
    }

    public record UsageReadingProvenanceDto(
            UUID id,
            String subscriptionId,
            String contractId,
            String metricCode,
            BigDecimal quantity,
            String unitOfMeasure,
            Instant windowStart,
            Instant windowEnd,
            String payloadDigest,
            MeterReadingStatus readingStatus,
            MeterSourceKind sourceKind,
            String attestedBy,
            Instant attestedAt,
            String attestationMethod,
            UUID supersedesRecordId
    ) {
    }

    public record CorrectReadingResponse(
            UsageReadingProvenanceDto priorReading,
            UsageReadingProvenanceDto supersedingReading
    ) {
    }

    public record SnapshotReadingDto(
            UUID id,
            UUID usageRecordId,
            BigDecimal pinnedQuantity,
            MeterReadingStatus pinnedStatus,
            String pinnedDigest
    ) {
    }

    public record TrueUpMeterSnapshotDto(
            UUID id,
            UUID contractId,
            String subscriptionId,
            String metricCode,
            Instant windowStart,
            Instant windowEnd,
            TrueUpSnapshotStatus status,
            String contentHash,
            Instant frozenAt,
            String frozenBy,
            String policyVersion,
            List<SnapshotReadingDto> readings
    ) {
    }

    public record MeterReadingDisputeDto(
            UUID id,
            UUID usageRecordId,
            UUID snapshotId,
            boolean postFreeze,
            MeterDisputeStatus status,
            boolean writesSnapshot,
            boolean reopensSnapshot,
            boolean applied,
            String reason,
            String openedBy,
            Instant openedAt
    ) {
    }
}
