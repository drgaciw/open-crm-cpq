package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.activity.ContactAutoCaptureService.AutoCaptureCounts;
import com.opencrm.crm.activity.MailboxConnectionService.MailboxConnectionRecord;
import com.opencrm.crm.activity.MailboxDtos.MailboxStatus;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncRequest;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncResponse;
import com.opencrm.crm.activity.MailboxDtos.ParticipantInput;
import com.opencrm.crm.activity.MailboxDtos.SyncItemInput;
import com.opencrm.crm.api.ContactConsentPort;
import com.opencrm.crm.api.ContactSuppressionPort;
import com.opencrm.crm.duplicate.DomainNormalizer;
import com.opencrm.crm.duplicate.FreeMailDomains;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Incremental mailbox & calendar sync executor (DRG-521 / ADR-030 D-04, D-05, D-06).
 *
 * <p>Enforces:
 * <ul>
 *   <li>Sync cursor progression, provider throttling ({@code retry_after} + {@code THROTTLED}), and visible
 *       {@code last_error} while preserving the previous cursor on throttle or error.</li>
 *   <li>Personal mail dropped at ingest (0 {@code activities} rows written when no non-suppressed external
 *       participant matches an active CRM contact or non-free-mail CRM organization).</li>
 *   <li>BC-19-04 consent check ({@link ContactConsentPort}) before ingesting mail/events for matched contacts.</li>
 *   <li>Idempotent {@code EMAIL} / {@code MEETING} writes with {@code owner_user_id} and {@code body_shared = false}
 *       by default, plus owner-only body sharing.</li>
 * </ul>
 */
@Service
public class MailboxSyncService {

    public static final String CONSENT_PURPOSE_EMAIL_PROCESSING = "email_processing";

    private final JdbcTemplate jdbcTemplate;
    private final MailboxConnectionService connectionService;
    private final MailboxTokenEncryptor tokenEncryptor;
    private final ActivityRepository activityRepository;
    private final ContactConsentPort contactConsentPort;
    private final ContactSuppressionPort suppressionPort;
    private final ContactAutoCaptureService autoCaptureService;
    private final Clock clock;

    public MailboxSyncService(
            JdbcTemplate jdbcTemplate,
            MailboxConnectionService connectionService,
            MailboxTokenEncryptor tokenEncryptor,
            ActivityRepository activityRepository,
            ContactConsentPort contactConsentPort,
            ContactSuppressionPort suppressionPort,
            ContactAutoCaptureService autoCaptureService,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.connectionService = connectionService;
        this.tokenEncryptor = tokenEncryptor;
        this.activityRepository = activityRepository;
        this.contactConsentPort = contactConsentPort;
        this.suppressionPort = suppressionPort;
        this.autoCaptureService = autoCaptureService;
        this.clock = clock;
    }

    @Transactional
    public MailboxSyncResponse sync(
            String tenantId,
            String userId,
            long connectionId,
            MailboxSyncRequest request) {
        MailboxConnectionRecord connection = connectionService.loadOwnedConnection(tenantId, userId, connectionId);
        if (connection.status() == MailboxStatus.DISCONNECTED) {
            throw new BusinessException(
                    "Mailbox connection is disconnected",
                    HttpStatus.CONFLICT,
                    "MAILBOX_DISCONNECTED");
        }
        // Validate that encrypted OAuth token can be decrypted with configured key before syncing.
        tokenEncryptor.decrypt(connection.encryptedAccessToken());

        Instant now = clock.instant();
        if (connection.retryAfter() != null && now.isBefore(connection.retryAfter())) {
            throw new BusinessException(
                    "Mailbox sync is throttled until " + connection.retryAfter(),
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MAILBOX_THROTTLED");
        }

        if (request != null && request.providerRetryAfter() != null) {
            String message = (request.providerError() != null && !request.providerError().isBlank())
                    ? request.providerError().strip()
                    : "Provider rate limit reached (429)";
            jdbcTemplate.update(
                    """
                    UPDATE mailbox_connections
                    SET status = 'THROTTLED',
                        retry_after = ?,
                        last_error = ?,
                        updated_at = ?
                    WHERE id = ? AND tenant_id = ?
                    """,
                    Timestamp.from(request.providerRetryAfter()),
                    message,
                    Timestamp.from(now),
                    connection.id(),
                    connection.tenantId()
            );
            return new MailboxSyncResponse(
                    connection.id(),
                    MailboxStatus.THROTTLED.name(),
                    connection.syncCursor(),
                    request.providerRetryAfter(),
                    message,
                    connection.lastSyncedAt(),
                    0, 0, 0, 0, 0, 0, 0
            );
        }

        if (request != null && request.providerError() != null && !request.providerError().isBlank()) {
            String message = request.providerError().strip();
            jdbcTemplate.update(
                    """
                    UPDATE mailbox_connections
                    SET status = 'ERROR',
                        last_error = ?,
                        updated_at = ?
                    WHERE id = ? AND tenant_id = ?
                    """,
                    message,
                    Timestamp.from(now),
                    connection.id(),
                    connection.tenantId()
            );
            return new MailboxSyncResponse(
                    connection.id(),
                    MailboxStatus.ERROR.name(),
                    connection.syncCursor(),
                    connection.retryAfter(),
                    message,
                    connection.lastSyncedAt(),
                    0, 0, 0, 0, 0, 0, 0
            );
        }

        int ingestedCount = 0;
        int duplicateSkippedCount = 0;
        int droppedPersonalCount = 0;
        int skippedNoConsentCount = 0;
        int suppressedSkippedCount = 0;
        int suggestionsCreatedCount = 0;
        int contactsAutoCreatedCount = 0;

        List<SyncItemInput> items = request == null || request.items() == null ? List.of() : request.items();
        String ownerEmail = DomainNormalizer.normalizeEmail(connection.mailboxEmail());

        for (SyncItemInput item : items) {
            ActivityType type = parseSyncActivityType(item.type());
            String externalRef = item.externalRef().strip();

            List<ParticipantInput> externalParticipants = new ArrayList<>();
            for (ParticipantInput participant : item.participants()) {
                String normalized = DomainNormalizer.normalizeEmail(participant.email());
                if (normalized != null && !normalized.equals(ownerEmail)) {
                    externalParticipants.add(new ParticipantInput(normalized, participant.displayName()));
                }
            }

            List<ContactMatch> matchedContacts = new ArrayList<>();
            List<ParticipantInput> unknownParticipants = new ArrayList<>();
            Long matchedOrgId = null;
            int itemSuppressed = 0;

            for (ParticipantInput participant : externalParticipants) {
                if (suppressionPort.isEmailSuppressed(connection.tenantId(), participant.email())) {
                    itemSuppressed++;
                    continue;
                }
                ContactMatch contactMatch = findActiveContact(participant.email());
                if (contactMatch != null) {
                    matchedContacts.add(contactMatch);
                    if (matchedOrgId == null && contactMatch.organizationId() != null) {
                        matchedOrgId = contactMatch.organizationId();
                    }
                } else {
                    unknownParticipants.add(participant);
                    String domain = DomainNormalizer.normalizeDomain(participant.email());
                    if (matchedOrgId == null && domain != null && !FreeMailDomains.isFreeMail(domain)) {
                        matchedOrgId = autoCaptureService.findOrganizationIdByDomain(domain);
                    }
                }
            }

            // Personal mail drop at ingest (ADR-030 D-04): zero DB rows written if no CRM match.
            if (matchedContacts.isEmpty() && matchedOrgId == null) {
                if (itemSuppressed > 0) {
                    suppressedSkippedCount += itemSuppressed;
                } else {
                    droppedPersonalCount++;
                }
                continue;
            }

            // BC-19-04 consent gate (ADR-030 D-06): matched known contacts require GRANTED consent.
            Long consentedContactId = null;
            if (!matchedContacts.isEmpty()) {
                for (ContactMatch match : matchedContacts) {
                    if (contactConsentPort.isGranted(match.id(), CONSENT_PURPOSE_EMAIL_PROCESSING, connection.tenantId())) {
                        consentedContactId = match.id();
                        if (matchedOrgId == null && match.organizationId() != null) {
                            matchedOrgId = match.organizationId();
                        }
                        break;
                    }
                }
                if (consentedContactId == null) {
                    skippedNoConsentCount++;
                    continue;
                }
            }

            suppressedSkippedCount += itemSuppressed;

            if (alreadyIngested(connection.id(), type, externalRef)) {
                duplicateSkippedCount++;
            } else {
                Activity activity = new Activity();
                activity.setType(type);
                activity.setSubject(trimToNull(item.subject()));
                activity.setBody(trimToNull(item.body()));
                activity.setContactId(consentedContactId);
                activity.setOrganizationId(matchedOrgId);
                activity.setAuthorId(connection.userId());
                activity.setAuthorKind(ActivityAuthorKind.USER);
                activity.setOccurredAt(item.occurredAt() != null ? item.occurredAt() : now);
                activity.setOwnerUserId(connection.userId());
                activity.setBodyShared(false);
                activity.setMailboxConnectionId(connection.id());
                if (type == ActivityType.EMAIL) {
                    activity.setEmailThreadRef(externalRef);
                } else {
                    activity.setCalendarEventRef(externalRef);
                }
                activityRepository.save(activity);
                ingestedCount++;
            }

            if (!unknownParticipants.isEmpty()) {
                AutoCaptureCounts counts = autoCaptureService.processUnknownParticipants(
                        connection.tenantId(),
                        connection.userId(),
                        connection.id(),
                        connection.autoCreate(),
                        type.name(),
                        externalRef,
                        unknownParticipants
                );
                suppressedSkippedCount += counts.suppressedSkipped();
                suggestionsCreatedCount += counts.suggestionsCreated();
                contactsAutoCreatedCount += counts.contactsAutoCreated();
            }
        }

        String updatedCursor = (request != null && request.nextCursor() != null && !request.nextCursor().isBlank())
                ? request.nextCursor().strip()
                : connection.syncCursor();

        jdbcTemplate.update(
                """
                UPDATE mailbox_connections
                SET sync_cursor = ?,
                    retry_after = NULL,
                    last_error = NULL,
                    last_synced_at = ?,
                    status = 'CONNECTED',
                    updated_at = ?
                WHERE id = ? AND tenant_id = ?
                """,
                updatedCursor,
                Timestamp.from(now),
                Timestamp.from(now),
                connection.id(),
                connection.tenantId()
        );

        return new MailboxSyncResponse(
                connection.id(),
                MailboxStatus.CONNECTED.name(),
                updatedCursor,
                null,
                null,
                now,
                ingestedCount,
                duplicateSkippedCount,
                droppedPersonalCount,
                skippedNoConsentCount,
                suppressedSkippedCount,
                suggestionsCreatedCount,
                contactsAutoCreatedCount
        );
    }

    /**
     * Explicit owner-only body share (ADR-030 D-05): flips {@code body_shared = true} on an ingested
     * {@code EMAIL}/{@code MEETING} activity so other users in the tenant can view its body.
     */
    @Transactional
    public ActivityDto shareActivityBody(String tenantId, String userId, long activityId) {
        Activity activity = activityRepository.findByIdAndDeletedFalse(activityId)
                .orElseThrow(() -> new ResourceNotFoundException("Activity", activityId));
        if (activity.getType() != ActivityType.EMAIL && activity.getType() != ActivityType.MEETING) {
            throw new BusinessException(
                    "Only ingested EMAIL or MEETING activities support body sharing",
                    HttpStatus.BAD_REQUEST,
                    "ACTIVITY_NOT_SHAREABLE");
        }
        if (activity.getMailboxConnectionId() != null) {
            Boolean sameTenant = jdbcTemplate.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM mailbox_connections WHERE id = ? AND tenant_id = ?)",
                    Boolean.class,
                    activity.getMailboxConnectionId(),
                    tenantId
            );
            if (!Boolean.TRUE.equals(sameTenant)) {
                throw new ResourceNotFoundException("Activity", activityId);
            }
        }
        if (activity.getOwnerUserId() == null || !activity.getOwnerUserId().equals(userId)) {
            throw new BusinessException(
                    "Only the mailbox owner can share this activity body",
                    HttpStatus.FORBIDDEN,
                    "ACTIVITY_SHARE_FORBIDDEN");
        }
        activity.setBodyShared(true);
        Activity saved = activityRepository.save(activity);
        return ActivityMapper.toDtoForViewer(saved, userId);
    }

    private boolean alreadyIngested(Long connectionId, ActivityType type, String externalRef) {
        String column = type == ActivityType.EMAIL ? "email_thread_ref" : "calendar_event_ref";
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM activities WHERE mailbox_connection_id = ? AND " + column + " = ? AND is_deleted = FALSE)",
                Boolean.class,
                connectionId,
                externalRef
        );
        return Boolean.TRUE.equals(exists);
    }

    private ContactMatch findActiveContact(String normalizedEmail) {
        List<ContactMatch> rows = jdbcTemplate.query(
                """
                SELECT id, organization_id FROM contacts
                WHERE is_deleted = FALSE
                  AND archived_at IS NULL
                  AND LOWER(email) = ?
                ORDER BY id ASC
                LIMIT 1
                """,
                (rs, rowNum) -> new ContactMatch(
                        rs.getLong("id"),
                        rs.getObject("organization_id") == null ? null : rs.getLong("organization_id")
                ),
                normalizedEmail
        );
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static ActivityType parseSyncActivityType(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            throw new BusinessException("Sync item type is required", HttpStatus.BAD_REQUEST, "INVALID_SYNC_ITEM_TYPE");
        }
        String normalized = rawType.strip().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "EMAIL" -> ActivityType.EMAIL;
            case "MEETING" -> ActivityType.MEETING;
            default -> throw new BusinessException(
                    "Mailbox sync accepts EMAIL or MEETING items only",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_SYNC_ITEM_TYPE");
        };
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ContactMatch(Long id, Long organizationId) {
    }
}
