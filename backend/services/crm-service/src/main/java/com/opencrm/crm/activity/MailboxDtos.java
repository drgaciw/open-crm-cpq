package com.opencrm.crm.activity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * Request and response DTOs for DRG-521 (mailbox/calendar OAuth & sync) and DRG-522 (contact auto-capture).
 *
 * <p>No connection response ever exposes plaintext or encrypted OAuth tokens.
 */
public final class MailboxDtos {

    private MailboxDtos() {
    }

    public enum MailboxProvider {
        GOOGLE,
        MICROSOFT
    }

    public enum MailboxStatus {
        CONNECTED,
        THROTTLED,
        ERROR,
        DISCONNECTED
    }

    public enum SuggestionStatus {
        PENDING,
        APPROVED,
        DISMISSED
    }

    public record ConnectMailboxRequest(
            @NotBlank String provider,
            @NotBlank @Email @Size(max = 255) String mailboxEmail,
            @NotEmpty List<@NotBlank String> scopes,
            @NotBlank String accessToken,
            String refreshToken,
            Instant tokenExpiresAt
    ) {
    }

    public record AutoCaptureSettingRequest(
            boolean autoCreate
    ) {
    }

    public record MailboxConnectionResponse(
            Long id,
            String tenantId,
            String userId,
            String provider,
            String mailboxEmail,
            List<String> scopes,
            String status,
            boolean autoCreate,
            String syncCursor,
            Instant retryAfter,
            String lastError,
            Instant lastSyncedAt,
            Instant tokenExpiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ParticipantInput(
            @NotBlank String email,
            String displayName
    ) {
    }

    public record SyncItemInput(
            @NotBlank String type,
            @NotBlank @Size(max = 512) String externalRef,
            @Size(max = 500) String subject,
            String body,
            Instant occurredAt,
            @NotEmpty List<@Valid ParticipantInput> participants
    ) {
    }

    public record MailboxSyncRequest(
            List<@Valid SyncItemInput> items,
            @Size(max = 512) String nextCursor,
            Instant providerRetryAfter,
            String providerError
    ) {
    }

    public record MailboxSyncResponse(
            Long connectionId,
            String status,
            String syncCursor,
            Instant retryAfter,
            String lastError,
            Instant lastSyncedAt,
            int ingestedCount,
            int duplicateSkippedCount,
            int droppedPersonalCount,
            int skippedNoConsentCount,
            int suppressedSkippedCount,
            int suggestionsCreatedCount,
            int contactsAutoCreatedCount
    ) {
    }

    public record ContactCaptureSuggestionResponse(
            Long id,
            String tenantId,
            Long mailboxConnectionId,
            String email,
            String displayName,
            String inferredDomain,
            Long inferredOrganizationId,
            String sourceType,
            String sourceRef,
            String status,
            Long createdContactId,
            Instant createdAt,
            Instant decidedAt,
            String decidedBy
    ) {
    }
}
