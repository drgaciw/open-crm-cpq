package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.activity.MailboxDtos.ConnectMailboxRequest;
import com.opencrm.crm.activity.MailboxDtos.MailboxConnectionResponse;
import com.opencrm.crm.activity.MailboxDtos.MailboxProvider;
import com.opencrm.crm.activity.MailboxDtos.MailboxStatus;
import com.opencrm.crm.duplicate.DomainNormalizer;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Per-user Google/Microsoft mailbox & calendar OAuth connection lifecycle (DRG-521 / ADR-030 D-03).
 *
 * <p>Enforces least-privilege read-only scopes, encrypts access and refresh tokens via AES-256-GCM
 * ({@link MailboxTokenEncryptor}), defaults {@code auto_create = false}, and hard-clears encrypted tokens
 * on disconnect.
 */
@Service
public class MailboxConnectionService {

    private static final Map<String, String> GOOGLE_ALLOWED_SCOPES = Map.of(
            "gmail.readonly", "gmail.readonly",
            "https://www.googleapis.com/auth/gmail.readonly", "gmail.readonly",
            "calendar.readonly", "calendar.readonly",
            "https://www.googleapis.com/auth/calendar.readonly", "calendar.readonly"
    );

    private static final Map<String, String> MICROSOFT_ALLOWED_SCOPES = Map.of(
            "mail.read", "Mail.Read",
            "calendars.read", "Calendars.Read"
    );

    private static final RowMapper<MailboxConnectionRecord> CONNECTION_ROW_MAPPER = (rs, _) -> {
        Timestamp expiresTs = rs.getTimestamp("token_expires_at");
        Timestamp retryTs = rs.getTimestamp("retry_after");
        Timestamp syncedTs = rs.getTimestamp("last_synced_at");
        return new MailboxConnectionRecord(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                MailboxProvider.valueOf(rs.getString("provider")),
                rs.getString("mailbox_email"),
                rs.getString("oauth_scopes"),
                rs.getString("encrypted_access_token"),
                rs.getString("encrypted_refresh_token"),
                expiresTs == null ? null : expiresTs.toInstant(),
                rs.getString("sync_cursor"),
                retryTs == null ? null : retryTs.toInstant(),
                rs.getString("last_error"),
                syncedTs == null ? null : syncedTs.toInstant(),
                rs.getBoolean("auto_create"),
                MailboxStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    };

    private final JdbcTemplate jdbcTemplate;
    private final MailboxTokenEncryptor tokenEncryptor;
    private final Clock clock;

    public MailboxConnectionService(
            JdbcTemplate jdbcTemplate,
            MailboxTokenEncryptor tokenEncryptor,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.tokenEncryptor = tokenEncryptor;
        this.clock = clock;
    }

    @Transactional
    public MailboxConnectionResponse connect(String tenantId, String userId, ConnectMailboxRequest request) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        String cleanUser = requireNonBlank(userId, "Authenticated user is required", HttpStatus.UNAUTHORIZED, "ACTOR_REQUIRED");
        MailboxProvider provider = parseProvider(request.provider());
        String mailboxEmail = DomainNormalizer.normalizeEmail(request.mailboxEmail());
        if (mailboxEmail == null || !mailboxEmail.contains("@")) {
            throw new BusinessException("Valid mailbox email is required", HttpStatus.BAD_REQUEST, "INVALID_MAILBOX_EMAIL");
        }
        List<String> canonicalScopes = validateLeastPrivilegeScopes(provider, request.scopes());
        String scopesCsv = String.join(",", canonicalScopes);

        String encryptedAccess = tokenEncryptor.encrypt(request.accessToken());
        String encryptedRefresh = (request.refreshToken() != null && !request.refreshToken().isBlank())
                ? tokenEncryptor.encrypt(request.refreshToken())
                : null;
        Instant now = clock.instant();
        Timestamp expiresAt = request.tokenExpiresAt() == null ? null : Timestamp.from(request.tokenExpiresAt());

        Long id = jdbcTemplate.queryForObject(
                """
                INSERT INTO mailbox_connections
                    (tenant_id, user_id, provider, mailbox_email, oauth_scopes,
                     encrypted_access_token, encrypted_refresh_token, token_expires_at,
                     auto_create, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, FALSE, 'CONNECTED', ?, ?)
                ON CONFLICT (tenant_id, user_id, provider, mailbox_email)
                DO UPDATE SET
                    oauth_scopes = EXCLUDED.oauth_scopes,
                    encrypted_access_token = EXCLUDED.encrypted_access_token,
                    encrypted_refresh_token = EXCLUDED.encrypted_refresh_token,
                    token_expires_at = EXCLUDED.token_expires_at,
                    status = 'CONNECTED',
                    retry_after = NULL,
                    last_error = NULL,
                    updated_at = EXCLUDED.updated_at
                RETURNING id
                """,
                Long.class,
                cleanTenant,
                cleanUser,
                provider.name(),
                mailboxEmail,
                scopesCsv,
                encryptedAccess,
                encryptedRefresh,
                expiresAt,
                Timestamp.from(now),
                Timestamp.from(now)
        );
        return toResponse(loadOwnedConnection(cleanTenant, cleanUser, id));
    }

    @Transactional(readOnly = true)
    public List<MailboxConnectionResponse> list(String tenantId, String userId) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        String cleanUser = requireNonBlank(userId, "Authenticated user is required", HttpStatus.UNAUTHORIZED, "ACTOR_REQUIRED");
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, user_id, provider, mailbox_email, oauth_scopes,
                       encrypted_access_token, encrypted_refresh_token, token_expires_at,
                       sync_cursor, retry_after, last_error, last_synced_at,
                       auto_create, status, created_at, updated_at
                FROM mailbox_connections
                WHERE tenant_id = ? AND user_id = ?
                ORDER BY id ASC
                """,
                CONNECTION_ROW_MAPPER,
                cleanTenant,
                cleanUser
        ).stream().map(MailboxConnectionService::toResponse).toList();
    }

    @Transactional
    public MailboxConnectionResponse updateAutoCreate(
            String tenantId,
            String userId,
            long connectionId,
            boolean autoCreate) {
        MailboxConnectionRecord existing = loadOwnedConnection(tenantId, userId, connectionId);
        Instant now = clock.instant();
        jdbcTemplate.update(
                "UPDATE mailbox_connections SET auto_create = ?, updated_at = ? WHERE id = ? AND tenant_id = ?",
                autoCreate,
                Timestamp.from(now),
                existing.id(),
                existing.tenantId()
        );
        return toResponse(loadOwnedConnection(existing.tenantId(), existing.userId(), existing.id()));
    }

    @Transactional
    public MailboxConnectionResponse disconnect(String tenantId, String userId, long connectionId) {
        MailboxConnectionRecord existing = loadOwnedConnection(tenantId, userId, connectionId);
        Instant now = clock.instant();
        jdbcTemplate.update(
                """
                UPDATE mailbox_connections
                SET encrypted_access_token = NULL,
                    encrypted_refresh_token = NULL,
                    token_expires_at = NULL,
                    retry_after = NULL,
                    last_error = NULL,
                    status = 'DISCONNECTED',
                    updated_at = ?
                WHERE id = ? AND tenant_id = ?
                """,
                Timestamp.from(now),
                existing.id(),
                existing.tenantId()
        );
        return toResponse(loadOwnedConnection(existing.tenantId(), existing.userId(), existing.id()));
    }

    MailboxConnectionRecord loadOwnedConnection(String tenantId, String userId, long connectionId) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        String cleanUser = requireNonBlank(userId, "Authenticated user is required", HttpStatus.UNAUTHORIZED, "ACTOR_REQUIRED");
        List<MailboxConnectionRecord> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, user_id, provider, mailbox_email, oauth_scopes,
                       encrypted_access_token, encrypted_refresh_token, token_expires_at,
                       sync_cursor, retry_after, last_error, last_synced_at,
                       auto_create, status, created_at, updated_at
                FROM mailbox_connections
                WHERE id = ? AND tenant_id = ?
                """,
                CONNECTION_ROW_MAPPER,
                connectionId,
                cleanTenant
        );
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("MailboxConnection", connectionId);
        }
        MailboxConnectionRecord record = rows.getFirst();
        if (!cleanUser.equals(record.userId())) {
            throw new BusinessException(
                    "Mailbox connection belongs to another user",
                    HttpStatus.FORBIDDEN,
                    "MAILBOX_FORBIDDEN");
        }
        return record;
    }

    static MailboxProvider parseProvider(String rawProvider) {
        if (rawProvider == null || rawProvider.isBlank()) {
            throw new BusinessException("Mailbox provider is required", HttpStatus.BAD_REQUEST, "INVALID_MAILBOX_PROVIDER");
        }
        try {
            return MailboxProvider.valueOf(rawProvider.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Mailbox provider must be GOOGLE or MICROSOFT",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MAILBOX_PROVIDER");
        }
    }

    static List<String> validateLeastPrivilegeScopes(MailboxProvider provider, List<String> rawScopes) {
        if (rawScopes == null || rawScopes.isEmpty()) {
            throw new BusinessException(
                    "At least one read-only OAuth scope is required",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OAUTH_SCOPE");
        }
        Map<String, String> allowed = provider == MailboxProvider.GOOGLE
                ? GOOGLE_ALLOWED_SCOPES
                : MICROSOFT_ALLOWED_SCOPES;
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawScopes) {
            if (raw == null || raw.isBlank()) {
                throw new BusinessException("OAuth scope must not be blank", HttpStatus.BAD_REQUEST, "INVALID_OAUTH_SCOPE");
            }
            String key = raw.strip().toLowerCase(Locale.ROOT);
            String canonical = allowed.get(key);
            if (canonical == null) {
                throw new BusinessException(
                        "Scope '" + raw.strip() + "' is not permitted; only least-privilege read scopes are allowed for " + provider,
                        HttpStatus.BAD_REQUEST,
                        "INVALID_OAUTH_SCOPE");
            }
            normalized.add(canonical);
        }
        return new ArrayList<>(normalized);
    }

    static MailboxConnectionResponse toResponse(MailboxConnectionRecord record) {
        List<String> scopes = record.oauthScopes() == null || record.oauthScopes().isBlank()
                ? List.of()
                : Arrays.stream(record.oauthScopes().split(","))
                        .map(text -> text.strip())
                        .filter(s -> !s.isEmpty())
                        .toList();
        return new MailboxConnectionResponse(
                record.id(),
                record.tenantId(),
                record.userId(),
                record.provider().name(),
                record.mailboxEmail(),
                scopes,
                record.status().name(),
                record.autoCreate(),
                record.syncCursor(),
                record.retryAfter(),
                record.lastError(),
                record.lastSyncedAt(),
                record.tokenExpiresAt(),
                record.createdAt(),
                record.updatedAt()
        );
    }

    private static String requireNonBlank(String value, String message, HttpStatus status, String code) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, status, code);
        }
        return value.strip();
    }

    record MailboxConnectionRecord(
            Long id,
            String tenantId,
            String userId,
            MailboxProvider provider,
            String mailboxEmail,
            String oauthScopes,
            String encryptedAccessToken,
            String encryptedRefreshToken,
            Instant tokenExpiresAt,
            String syncCursor,
            Instant retryAfter,
            String lastError,
            Instant lastSyncedAt,
            boolean autoCreate,
            MailboxStatus status,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
