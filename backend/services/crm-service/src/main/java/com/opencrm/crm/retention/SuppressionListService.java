package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.api.ContactSuppressionPort;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedContactResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedDomainResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Tenant-scoped hashed contact email and normalized domain suppression lists (DRG-516 / ADR-033 D-04).
 *
 * <p>Contact emails are never stored in plaintext in {@code suppressed_contacts}; every write normalizes
 * ({@code trim + lowercase}) and hashes with SHA-256 before persistence.
 */
@Service
public class SuppressionListService implements ContactSuppressionPort {

    private static final HexFormat LOWER_HEX = HexFormat.of();

    private static final RowMapper<SuppressedContactResponse> CONTACT_ROW_MAPPER = (rs, rowNum) ->
            new SuppressedContactResponse(
                    rs.getLong("id"),
                    rs.getString("tenant_id"),
                    rs.getString("email_sha256"),
                    rs.getString("reason"),
                    rs.getTimestamp("suppressed_at").toInstant(),
                    rs.getString("suppressed_by")
            );

    private static final RowMapper<SuppressedDomainResponse> DOMAIN_ROW_MAPPER = (rs, rowNum) ->
            new SuppressedDomainResponse(
                    rs.getLong("id"),
                    rs.getString("tenant_id"),
                    rs.getString("domain_normalized"),
                    rs.getString("reason"),
                    rs.getTimestamp("suppressed_at").toInstant(),
                    rs.getString("suppressed_by")
            );

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public SuppressionListService(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /**
     * Normalizes an email address ({@code trim().toLowerCase(Locale.ROOT)}) and returns its 64-char
     * lowercase SHA-256 hex digest.
     */
    public String hashEmail(String rawEmail) {
        String normalized = normalizeEmail(rawEmail);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            return LOWER_HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }

    /**
     * Normalizes a domain, website URL, or email address to a canonical lowercase host without
     * leading {@code www.} or trailing dot.
     */
    public String normalizeDomain(String rawDomainOrEmail) {
        if (rawDomainOrEmail == null || rawDomainOrEmail.isBlank()) {
            throw new BusinessException("Domain must not be blank", HttpStatus.BAD_REQUEST, "INVALID_DOMAIN");
        }
        String candidate = rawDomainOrEmail.strip().toLowerCase(Locale.ROOT);
        int atIndex = candidate.lastIndexOf('@');
        if (atIndex >= 0) {
            candidate = candidate.substring(atIndex + 1).strip();
        } else if (candidate.contains("://")) {
            try {
                String host = URI.create(candidate).getHost();
                candidate = host == null ? "" : host.strip().toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException ex) {
                throw new BusinessException("Invalid domain or website URL", HttpStatus.BAD_REQUEST, "INVALID_DOMAIN");
            }
        } else {
            int slash = candidate.indexOf('/');
            if (slash >= 0) {
                candidate = candidate.substring(0, slash);
            }
            int colon = candidate.indexOf(':');
            if (colon >= 0) {
                candidate = candidate.substring(0, colon);
            }
        }
        while (candidate.endsWith(".")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        if (candidate.startsWith("www.")) {
            candidate = candidate.substring(4);
        }
        if (candidate.isBlank() || !candidate.contains(".") || candidate.startsWith(".")
                || candidate.contains("..") || candidate.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException("Invalid domain value", HttpStatus.BAD_REQUEST, "INVALID_DOMAIN");
        }
        return candidate;
    }

    /**
     * Returns {@code true} when either the SHA-256 hash of the normalized email is present in
     * {@code suppressed_contacts} OR its email domain is present in {@code suppressed_domains}.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean isEmailSuppressed(String tenantId, String rawEmail) {
        if (tenantId == null || tenantId.isBlank() || rawEmail == null || rawEmail.isBlank()) {
            return false;
        }
        String cleanTenant = tenantId.strip();
        String emailHash;
        try {
            emailHash = hashEmail(rawEmail);
        } catch (BusinessException ex) {
            return false;
        }
        Boolean emailMatched = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM suppressed_contacts WHERE tenant_id = ? AND email_sha256 = ?)",
                Boolean.class,
                cleanTenant,
                emailHash
        );
        if (Boolean.TRUE.equals(emailMatched)) {
            return true;
        }
        try {
            String domain = normalizeDomain(rawEmail);
            return isDomainSuppressed(cleanTenant, domain);
        } catch (BusinessException ex) {
            return false;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isDomainSuppressed(String tenantId, String rawDomain) {
        if (tenantId == null || tenantId.isBlank() || rawDomain == null || rawDomain.isBlank()) {
            return false;
        }
        String normalized;
        try {
            normalized = normalizeDomain(rawDomain);
        } catch (BusinessException ex) {
            return false;
        }
        Boolean domainMatched = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM suppressed_domains WHERE tenant_id = ? AND domain_normalized = ?)",
                Boolean.class,
                tenantId.strip(),
                normalized
        );
        return Boolean.TRUE.equals(domainMatched);
    }

    @Transactional
    public SuppressedContactResponse suppressEmail(String tenantId, String rawEmail, String reason, String actor) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", "TENANT_REQUIRED");
        String cleanReason = requireNonBlank(reason, "Suppression reason is required", "SUPPRESSION_REASON_REQUIRED");
        String cleanActor = requireNonBlank(actor, "Actor is required", "ACTOR_REQUIRED");
        String emailHash = hashEmail(rawEmail);
        Instant now = clock.instant();

        jdbcTemplate.update(
                """
                INSERT INTO suppressed_contacts (tenant_id, email_sha256, reason, suppressed_at, suppressed_by)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, email_sha256) DO NOTHING
                """,
                cleanTenant,
                emailHash,
                cleanReason,
                Timestamp.from(now),
                cleanActor
        );

        return jdbcTemplate.queryForObject(
                """
                SELECT id, tenant_id, email_sha256, reason, suppressed_at, suppressed_by
                FROM suppressed_contacts
                WHERE tenant_id = ? AND email_sha256 = ?
                """,
                CONTACT_ROW_MAPPER,
                cleanTenant,
                emailHash
        );
    }

    @Transactional
    public SuppressedDomainResponse suppressDomain(String tenantId, String rawDomain, String reason, String actor) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", "TENANT_REQUIRED");
        String cleanReason = requireNonBlank(reason, "Suppression reason is required", "SUPPRESSION_REASON_REQUIRED");
        String cleanActor = requireNonBlank(actor, "Actor is required", "ACTOR_REQUIRED");
        String normalizedDomain = normalizeDomain(rawDomain);
        Instant now = clock.instant();

        jdbcTemplate.update(
                """
                INSERT INTO suppressed_domains (tenant_id, domain_normalized, reason, suppressed_at, suppressed_by)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, domain_normalized) DO NOTHING
                """,
                cleanTenant,
                normalizedDomain,
                cleanReason,
                Timestamp.from(now),
                cleanActor
        );

        return jdbcTemplate.queryForObject(
                """
                SELECT id, tenant_id, domain_normalized, reason, suppressed_at, suppressed_by
                FROM suppressed_domains
                WHERE tenant_id = ? AND domain_normalized = ?
                """,
                DOMAIN_ROW_MAPPER,
                cleanTenant,
                normalizedDomain
        );
    }

    @Transactional(readOnly = true)
    public List<SuppressedContactResponse> listSuppressedContacts(String tenantId) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", "TENANT_REQUIRED");
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, email_sha256, reason, suppressed_at, suppressed_by
                FROM suppressed_contacts
                WHERE tenant_id = ?
                ORDER BY suppressed_at DESC, id DESC
                """,
                CONTACT_ROW_MAPPER,
                cleanTenant
        );
    }

    @Transactional(readOnly = true)
    public List<SuppressedDomainResponse> listSuppressedDomains(String tenantId) {
        String cleanTenant = requireNonBlank(tenantId, "Tenant is required", "TENANT_REQUIRED");
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, domain_normalized, reason, suppressed_at, suppressed_by
                FROM suppressed_domains
                WHERE tenant_id = ?
                ORDER BY suppressed_at DESC, id DESC
                """,
                DOMAIN_ROW_MAPPER,
                cleanTenant
        );
    }

    private static String normalizeEmail(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new BusinessException("Email must not be blank", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }
        String normalized = rawEmail.strip().toLowerCase(Locale.ROOT);
        int at = normalized.indexOf('@');
        if (at <= 0 || at != normalized.lastIndexOf('@') || at == normalized.length() - 1) {
            throw new BusinessException("Invalid email address", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }
        return normalized;
    }

    private static String requireNonBlank(String value, String message, String code) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.BAD_REQUEST, code);
        }
        return value.strip();
    }
}
