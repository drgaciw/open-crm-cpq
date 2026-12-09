package com.opencrm.crm.retention;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/**
 * Request and response DTOs for DRG-516 / ADR-033 record archive, retention purge, and suppression lists.
 *
 * <p>Suppression and purge audit responses are strictly PII-free: contact suppression exposes only the
 * normalized SHA-256 digest ({@code emailSha256}) and purge audit exposes only the record type, UUID,
 * mode, actor, timestamp, and reason.
 */
public final class ArchivePurgeSuppressionDtos {

    private ArchivePurgeSuppressionDtos() {
    }

    public record RecordArchiveResponse(
            String recordType,
            String recordId,
            String state,
            Instant archivedAt,
            String archivedBy
    ) {
    }

    public record RecordPurgeRequest(
            boolean onDemand,
            @NotBlank @Size(max = 255) String reason
    ) {
    }

    public record RecordPurgeResponse(
            Long auditId,
            String tenantId,
            String recordType,
            String recordId,
            String purgeMode,
            Instant purgedAt,
            String purgedBy,
            String reason,
            boolean suppressionRecorded
    ) {
    }

    public record SuppressContactRequest(
            @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 255) String reason
    ) {
    }

    public record SuppressedContactResponse(
            Long id,
            String tenantId,
            String emailSha256,
            String reason,
            Instant suppressedAt,
            String suppressedBy
    ) {
    }

    public record SuppressDomainRequest(
            @NotBlank @Size(max = 255) String domain,
            @NotBlank @Size(max = 255) String reason
    ) {
    }

    public record SuppressedDomainResponse(
            Long id,
            String tenantId,
            String domainNormalized,
            String reason,
            Instant suppressedAt,
            String suppressedBy
    ) {
    }
}
