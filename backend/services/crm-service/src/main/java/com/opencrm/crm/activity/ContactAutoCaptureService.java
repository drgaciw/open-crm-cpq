package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.activity.MailboxConnectionService.MailboxConnectionRecord;
import com.opencrm.crm.activity.MailboxDtos.ContactCaptureSuggestionResponse;
import com.opencrm.crm.activity.MailboxDtos.ParticipantInput;
import com.opencrm.crm.activity.MailboxDtos.SuggestionStatus;
import com.opencrm.crm.api.ContactCapturePort;
import com.opencrm.crm.api.ContactSuppressionPort;
import com.opencrm.crm.duplicate.DomainNormalizer;
import com.opencrm.crm.duplicate.FreeMailDomains;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Contact auto-capture from synced business emails and meetings (DRG-522 / ADR-030 / ADR-033).
 *
 * <p>Enforces:
 * <ul>
 *   <li>DRG-516 suppression gate ({@link ContactSuppressionPort}): suppressed emails and domains are skipped
 *       silently (neither auto-created nor suggested).</li>
 *   <li>Free-mail domain guard ({@link FreeMailDomains}): consumer domains never infer or create an organization.</li>
 *   <li>Organization domain inference: non-free-mail domains are normalized via {@link DomainNormalizer} and matched
 *       against active {@code organizations} rows without auto-creating organizations.</li>
 *   <li>Per-mailbox {@code auto_create} default {@code false}: creates {@code PENDING} review suggestions until
 *       explicitly enabled, with approve/dismiss workflow endpoints.</li>
 * </ul>
 */
@Service
public class ContactAutoCaptureService {

    private static final RowMapper<ContactCaptureSuggestionResponse> SUGGESTION_ROW_MAPPER = (rs, rowNum) -> {
        Long inferredOrgId = rs.getObject("inferred_organization_id") == null
                ? null : rs.getLong("inferred_organization_id");
        Long createdContactId = rs.getObject("created_contact_id") == null
                ? null : rs.getLong("created_contact_id");
        Timestamp decidedTs = rs.getTimestamp("decided_at");
        return new ContactCaptureSuggestionResponse(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getLong("mailbox_connection_id"),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getString("inferred_domain"),
                inferredOrgId,
                rs.getString("source_type"),
                rs.getString("source_ref"),
                rs.getString("status"),
                createdContactId,
                rs.getTimestamp("created_at").toInstant(),
                decidedTs == null ? null : decidedTs.toInstant(),
                rs.getString("decided_by")
        );
    };

    private final JdbcTemplate jdbcTemplate;
    private final MailboxConnectionService connectionService;
    private final ContactSuppressionPort suppressionPort;
    private final ContactCapturePort contactCapturePort;
    private final Clock clock;

    public ContactAutoCaptureService(
            JdbcTemplate jdbcTemplate,
            MailboxConnectionService connectionService,
            ContactSuppressionPort suppressionPort,
            ContactCapturePort contactCapturePort,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.connectionService = connectionService;
        this.suppressionPort = suppressionPort;
        this.contactCapturePort = contactCapturePort;
        this.clock = clock;
    }

    @Transactional
    public AutoCaptureCounts processUnknownParticipants(
            String tenantId,
            String ownerUserId,
            long connectionId,
            boolean autoCreate,
            String sourceType,
            String sourceRef,
            List<ParticipantInput> unknownParticipants) {
        int suppressedSkipped = 0;
        int suggestionsCreated = 0;
        int contactsAutoCreated = 0;
        Instant now = clock.instant();

        for (ParticipantInput participant : unknownParticipants) {
            String email = DomainNormalizer.normalizeEmail(participant.email());
            if (email == null || !email.contains("@")) {
                continue;
            }
            if (suppressionPort.isEmailSuppressed(tenantId, email)) {
                suppressedSkipped++;
                continue;
            }
            if (activeContactExists(email)) {
                continue;
            }

            String domain = DomainNormalizer.normalizeDomain(email);
            boolean freeMail = domain != null && FreeMailDomains.isFreeMail(domain);
            String inferredDomain = freeMail ? null : domain;
            Long inferredOrgId = freeMail ? null : findOrganizationIdByDomain(domain);

            if (autoCreate) {
                NameParts names = splitDisplayName(participant.displayName(), email);
                contactCapturePort.createCapturedContact(
                        names.firstName(), names.lastName(), email, inferredOrgId, ownerUserId);
                contactsAutoCreated++;
            } else {
                int inserted = jdbcTemplate.update(
                        """
                        INSERT INTO contact_capture_suggestions
                            (tenant_id, mailbox_connection_id, email, display_name,
                             inferred_domain, inferred_organization_id, source_type, source_ref,
                             status, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)
                        ON CONFLICT (tenant_id, mailbox_connection_id, email) DO NOTHING
                        """,
                        tenantId,
                        connectionId,
                        email,
                        trimToNull(participant.displayName()),
                        inferredDomain,
                        inferredOrgId,
                        sourceType,
                        sourceRef,
                        Timestamp.from(now)
                );
                if (inserted > 0) {
                    suggestionsCreated++;
                }
            }
        }
        return new AutoCaptureCounts(suppressedSkipped, suggestionsCreated, contactsAutoCreated);
    }

    @Transactional(readOnly = true)
    public List<ContactCaptureSuggestionResponse> listSuggestions(
            String tenantId,
            String userId,
            long connectionId) {
        MailboxConnectionRecord connection = connectionService.loadOwnedConnection(tenantId, userId, connectionId);
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, mailbox_connection_id, email, display_name,
                       inferred_domain, inferred_organization_id, source_type, source_ref,
                       status, created_contact_id, created_at, decided_at, decided_by
                FROM contact_capture_suggestions
                WHERE tenant_id = ? AND mailbox_connection_id = ?
                ORDER BY created_at DESC, id DESC
                """,
                SUGGESTION_ROW_MAPPER,
                connection.tenantId(),
                connection.id()
        );
    }

    @Transactional
    public ContactCaptureSuggestionResponse approveSuggestion(
            String tenantId,
            String userId,
            long suggestionId) {
        ContactCaptureSuggestionResponse suggestion = loadOwnedSuggestion(tenantId, userId, suggestionId);
        if (!SuggestionStatus.PENDING.name().equals(suggestion.status())) {
            throw new BusinessException(
                    "Suggestion has already been " + suggestion.status(),
                    HttpStatus.CONFLICT,
                    "SUGGESTION_ALREADY_DECIDED");
        }
        if (suppressionPort.isEmailSuppressed(tenantId, suggestion.email())) {
            throw new BusinessException(
                    "Contact email or domain is on the tenant suppression list",
                    HttpStatus.CONFLICT,
                    "IDENTITY_SUPPRESSED");
        }

        Long existingContactId = findActiveContactId(suggestion.email());
        Long contactId;
        if (existingContactId != null) {
            contactId = existingContactId;
        } else {
            NameParts names = splitDisplayName(suggestion.displayName(), suggestion.email());
            contactId = contactCapturePort.createCapturedContact(
                    names.firstName(),
                    names.lastName(),
                    suggestion.email(),
                    suggestion.inferredOrganizationId(),
                    userId
            );
        }

        Instant now = clock.instant();
        jdbcTemplate.update(
                """
                UPDATE contact_capture_suggestions
                SET status = 'APPROVED',
                    created_contact_id = ?,
                    decided_at = ?,
                    decided_by = ?
                WHERE id = ? AND tenant_id = ?
                """,
                contactId,
                Timestamp.from(now),
                userId,
                suggestion.id(),
                tenantId
        );
        return loadOwnedSuggestion(tenantId, userId, suggestionId);
    }

    @Transactional
    public ContactCaptureSuggestionResponse dismissSuggestion(
            String tenantId,
            String userId,
            long suggestionId) {
        ContactCaptureSuggestionResponse suggestion = loadOwnedSuggestion(tenantId, userId, suggestionId);
        if (!SuggestionStatus.PENDING.name().equals(suggestion.status())) {
            throw new BusinessException(
                    "Suggestion has already been " + suggestion.status(),
                    HttpStatus.CONFLICT,
                    "SUGGESTION_ALREADY_DECIDED");
        }

        Instant now = clock.instant();
        jdbcTemplate.update(
                """
                UPDATE contact_capture_suggestions
                SET status = 'DISMISSED',
                    decided_at = ?,
                    decided_by = ?
                WHERE id = ? AND tenant_id = ?
                """,
                Timestamp.from(now),
                userId,
                suggestion.id(),
                tenantId
        );
        return loadOwnedSuggestion(tenantId, userId, suggestionId);
    }

    Long findOrganizationIdByDomain(String normalizedDomain) {
        if (normalizedDomain == null || normalizedDomain.isBlank() || FreeMailDomains.isFreeMail(normalizedDomain)) {
            return null;
        }
        List<Long> direct = jdbcTemplate.query(
                """
                SELECT id FROM organizations
                WHERE is_deleted = FALSE
                  AND archived_at IS NULL
                  AND LOWER(COALESCE(website_domain, '')) = ?
                ORDER BY id ASC
                LIMIT 1
                """,
                (rs, rowNum) -> rs.getLong("id"),
                normalizedDomain
        );
        if (!direct.isEmpty()) {
            return direct.getFirst();
        }
        List<OrgWebsiteRow> candidates = jdbcTemplate.query(
                """
                SELECT id, website_domain, website FROM organizations
                WHERE is_deleted = FALSE
                  AND archived_at IS NULL
                  AND (website_domain IS NOT NULL OR website IS NOT NULL)
                ORDER BY id ASC
                """,
                (rs, rowNum) -> new OrgWebsiteRow(
                        rs.getLong("id"),
                        rs.getString("website_domain"),
                        rs.getString("website")
                )
        );
        for (OrgWebsiteRow row : candidates) {
            String candidateDomain = DomainNormalizer.normalizeDomain(
                    row.websiteDomain() != null && !row.websiteDomain().isBlank()
                            ? row.websiteDomain()
                            : row.website());
            if (normalizedDomain.equals(candidateDomain)) {
                return row.id();
            }
        }
        return null;
    }

    private boolean activeContactExists(String normalizedEmail) {
        return findActiveContactId(normalizedEmail) != null;
    }

    private Long findActiveContactId(String normalizedEmail) {
        List<Long> ids = jdbcTemplate.query(
                """
                SELECT id FROM contacts
                WHERE is_deleted = FALSE
                  AND archived_at IS NULL
                  AND LOWER(email) = ?
                ORDER BY id ASC
                LIMIT 1
                """,
                (rs, rowNum) -> rs.getLong("id"),
                normalizedEmail
        );
        return ids.isEmpty() ? null : ids.getFirst();
    }

    private ContactCaptureSuggestionResponse loadOwnedSuggestion(
            String tenantId,
            String userId,
            long suggestionId) {
        List<ContactCaptureSuggestionResponse> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, mailbox_connection_id, email, display_name,
                       inferred_domain, inferred_organization_id, source_type, source_ref,
                       status, created_contact_id, created_at, decided_at, decided_by
                FROM contact_capture_suggestions
                WHERE id = ? AND tenant_id = ?
                """,
                SUGGESTION_ROW_MAPPER,
                suggestionId,
                tenantId
        );
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("ContactCaptureSuggestion", suggestionId);
        }
        ContactCaptureSuggestionResponse suggestion = rows.getFirst();
        connectionService.loadOwnedConnection(tenantId, userId, suggestion.mailboxConnectionId());
        return suggestion;
    }

    static NameParts splitDisplayName(String displayName, String email) {
        String cleaned = trimToNull(displayName);
        if (cleaned != null) {
            String[] parts = cleaned.split("\\s+", 2);
            if (parts.length == 2 && !parts[1].isBlank()) {
                return new NameParts(parts[0], parts[1]);
            }
            return new NameParts(parts[0], "Contact");
        }
        String local = email.substring(0, email.indexOf('@'));
        String[] tokens = local.split("[._+-]+");
        if (tokens.length >= 2 && !tokens[0].isBlank() && !tokens[1].isBlank()) {
            return new NameParts(capitalize(tokens[0]), capitalize(tokens[1]));
        }
        return new NameParts(capitalize(local.isBlank() ? "Captured" : local), "Contact");
    }

    private static String capitalize(String value) {
        if (value == null || value.isBlank()) {
            return "Contact";
        }
        return value.substring(0, 1).toUpperCase(Locale.ROOT) + value.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record AutoCaptureCounts(
            int suppressedSkipped,
            int suggestionsCreated,
            int contactsAutoCreated
    ) {
    }

    record NameParts(String firstName, String lastName) {
    }

    private record OrgWebsiteRow(Long id, String websiteDomain, String website) {
    }
}
