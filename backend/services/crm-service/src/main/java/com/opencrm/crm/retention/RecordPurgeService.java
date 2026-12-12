package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordPurgeResponse;
import com.opencrm.security.CurrentActor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Irreversible retention-due purge and on-demand erasure executor (DRG-516 / ADR-033 D-02, D-03, D-04, D-05).
 *
 * <p>Enforces BC-20-05 {@link LegalHoldService} unconditionally before any deletion (both on the subject
 * record and on its parent organization when linked), evaluates retention windows via
 * {@link RetentionEvaluator} when {@code onDemand == false}, records hashed email / normalized domain
 * suppressions prior to deletion, hard-deletes dependent CRM rows, and appends a strictly PII-free entry to
 * {@code crm_purge_audit}.
 */
@Service
public class RecordPurgeService {

    static final String MODE_RETENTION_DUE = "RETENTION_DUE";
    static final String MODE_ON_DEMAND_ERASURE = "ON_DEMAND_ERASURE";

    private final JdbcTemplate jdbcTemplate;
    private final LegalHoldService legalHoldService;
    private final RetentionEvaluator retentionEvaluator;
    private final SuppressionListService suppressionListService;
    private final CurrentActor currentActor;
    private final Clock clock;
    private final ObjectProvider<CacheManager> cacheManagerProvider;

    public RecordPurgeService(
            JdbcTemplate jdbcTemplate,
            LegalHoldService legalHoldService,
            RetentionEvaluator retentionEvaluator,
            SuppressionListService suppressionListService,
            CurrentActor currentActor,
            Clock clock,
            ObjectProvider<CacheManager> cacheManagerProvider) {
        this.jdbcTemplate = jdbcTemplate;
        this.legalHoldService = legalHoldService;
        this.retentionEvaluator = retentionEvaluator;
        this.suppressionListService = suppressionListService;
        this.currentActor = currentActor;
        this.clock = clock;
        this.cacheManagerProvider = cacheManagerProvider;
    }

    @Transactional
    public RecordPurgeResponse purge(
            String tenantId,
            String rawRecordType,
            String recordId,
            boolean onDemand,
            String reason) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Purge reason is required", HttpStatus.BAD_REQUEST, "PURGE_REASON_REQUIRED");
        }
        String cleanTenant = tenantId.strip();
        String cleanReason = reason.strip();
        RetentionRecordType type = RetentionRecordType.parse(rawRecordType);
        String actor = RetentionActors.require(currentActor);
        Instant now = clock.instant();

        PurgeSubject subject = loadSubject(type, recordId);

        // Mandatory BC-20-05 legal hold gate for BOTH retention-due purge and on-demand erasure.
        legalHoldService.assertPurgeAllowed(cleanTenant, type, subject.uuid());
        if (subject.parentOrganizationUuid() != null && !subject.parentOrganizationUuid().isBlank()) {
            legalHoldService.assertPurgeAllowed(
                    cleanTenant, RetentionRecordType.ORGANIZATION, subject.parentOrganizationUuid());
        }

        if (!onDemand) {
            List<RetentionDecision> decisions = retentionEvaluator.evaluate(
                    cleanTenant,
                    List.of(new RetentionCandidate(type, subject.uuid(), subject.archivedAt())),
                    now
            );
            RetentionDecision.Outcome outcome = decisions.isEmpty()
                    ? RetentionDecision.Outcome.NOT_ARCHIVED
                    : decisions.getFirst().outcome();
            if (outcome == RetentionDecision.Outcome.LEGAL_HOLD) {
                throw new BusinessException(
                        "The record is under legal hold and cannot be purged",
                        HttpStatus.CONFLICT,
                        "LEGAL_HOLD_ACTIVE");
            }
            if (outcome != RetentionDecision.Outcome.PURGE_ELIGIBLE) {
                throw new BusinessException(
                        "Record is not yet eligible for retention purge (" + outcome.name() + ")",
                        HttpStatus.CONFLICT,
                        "RETENTION_NOT_DUE");
            }
        }

        if (type == RetentionRecordType.CONTACT) {
            Boolean hasConsent = jdbcTemplate.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM contact_consent WHERE contact_id = ?)",
                    Boolean.class,
                    subject.id()
            );
            if (Boolean.TRUE.equals(hasConsent)) {
                throw new BusinessException(
                        "Contact has append-only consent evidence that cannot be deleted by CRM purge",
                        HttpStatus.CONFLICT,
                        "CONSENT_EVIDENCE_PROTECTED");
            }
        }

        boolean suppressionRecorded = recordSuppression(cleanTenant, type, subject, cleanReason, actor);

        deleteDependents(cleanTenant, type, subject);

        int deleted = deleteSubjectWithHoldGuard(cleanTenant, type, subject);
        if (deleted == 0) {
            throw new BusinessException(
                    "The record is under legal hold and cannot be purged",
                    HttpStatus.CONFLICT,
                    "LEGAL_HOLD_ACTIVE");
        }

        String purgeMode = onDemand ? MODE_ON_DEMAND_ERASURE : MODE_RETENTION_DUE;
        Long auditId = jdbcTemplate.queryForObject(
                """
                INSERT INTO crm_purge_audit
                    (tenant_id, record_type, record_id, purge_mode, purged_at, purged_by, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                cleanTenant,
                type.name(),
                subject.uuid(),
                purgeMode,
                Timestamp.from(now),
                actor,
                cleanReason
        );

        evictCache(type, subject.id());

        return new RecordPurgeResponse(
                auditId,
                cleanTenant,
                type.name(),
                subject.uuid(),
                purgeMode,
                now,
                actor,
                cleanReason,
                suppressionRecorded
        );
    }

    private boolean recordSuppression(
            String tenantId,
            RetentionRecordType type,
            PurgeSubject subject,
            String reason,
            String actor) {
        if (type == RetentionRecordType.CONTACT && subject.email() != null && !subject.email().isBlank()) {
            suppressionListService.suppressEmail(tenantId, subject.email(), reason, actor);
            return true;
        }
        if (type == RetentionRecordType.ORGANIZATION) {
            String rawDomain = (subject.websiteDomain() != null && !subject.websiteDomain().isBlank())
                    ? subject.websiteDomain()
                    : subject.website();
            if (rawDomain != null && !rawDomain.isBlank()) {
                try {
                    suppressionListService.suppressDomain(tenantId, rawDomain, reason, actor);
                    return true;
                } catch (BusinessException ignoredInvalidWebsite) {
                    return false;
                }
            }
        }
        return false;
    }

    private void deleteDependents(String tenantId, RetentionRecordType type, PurgeSubject subject) {
        String numericId = Long.toString(subject.id());
        switch (type) {
            case CONTACT -> {
                deleteFacts("CONTACT", numericId, subject.uuid());
                jdbcTemplate.update("DELETE FROM contact_capture_suggestions WHERE created_contact_id = ?", subject.id());
                if (subject.email() != null && !subject.email().isBlank()) {
                    jdbcTemplate.update(
                            "DELETE FROM contact_capture_suggestions WHERE tenant_id = ? AND LOWER(email) = LOWER(?)",
                            tenantId, subject.email().strip());
                }
                jdbcTemplate.update("DELETE FROM activities WHERE contact_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM field_value WHERE contact_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM deal_buying_roles WHERE contact_id = ?", subject.id());
                jdbcTemplate.update("UPDATE deals SET primary_contact_id = NULL WHERE primary_contact_id = ?", subject.id());
                jdbcTemplate.update("UPDATE leads SET contact_id = NULL WHERE contact_id = ?", subject.id());
            }
            case ORGANIZATION -> {
                deleteFacts("ORGANIZATION", numericId, subject.uuid());
                jdbcTemplate.update(
                        "UPDATE contact_capture_suggestions SET inferred_organization_id = NULL WHERE inferred_organization_id = ?",
                        subject.id());
                jdbcTemplate.update("DELETE FROM activities WHERE organization_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM field_value WHERE organization_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM organization_territory_assignments WHERE organization_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM deal_registrations WHERE account_id = ?", subject.id());
                jdbcTemplate.update(
                        "DELETE FROM partner_account_scopes WHERE customer_organization_id = ? OR partner_account_id IN (SELECT id FROM partner_accounts WHERE organization_id = ?)",
                        subject.id(), subject.id());
                jdbcTemplate.update("DELETE FROM partner_accounts WHERE organization_id = ?", subject.id());
                jdbcTemplate.update(
                        "UPDATE account_hierarchy_changes SET previous_parent_organization_id = NULL WHERE previous_parent_organization_id = ?",
                        subject.id());
                jdbcTemplate.update(
                        "UPDATE account_hierarchy_changes SET new_parent_organization_id = NULL WHERE new_parent_organization_id = ?",
                        subject.id());
                jdbcTemplate.update("DELETE FROM account_hierarchy_changes WHERE child_organization_id = ?", subject.id());
                jdbcTemplate.update(
                        "DELETE FROM account_merges WHERE survivor_organization_id = ? OR merged_away_organization_id = ?",
                        subject.id(), subject.id());
                jdbcTemplate.update("UPDATE organizations SET parent_organization_id = NULL WHERE parent_organization_id = ?", subject.id());
                jdbcTemplate.update("UPDATE contacts SET organization_id = NULL WHERE organization_id = ?", subject.id());
                jdbcTemplate.update("UPDATE leads SET organization_id = NULL WHERE organization_id = ?", subject.id());
                jdbcTemplate.update("UPDATE deals SET organization_id = NULL WHERE organization_id = ?", subject.id());
            }
            case DEAL -> {
                jdbcTemplate.update("DELETE FROM activities WHERE deal_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM field_value WHERE deal_id = ?", subject.id());
                jdbcTemplate.update("DELETE FROM deal_buying_roles WHERE deal_id = ?", subject.id());
                jdbcTemplate.update("UPDATE leads SET converted_deal_id = NULL WHERE converted_deal_id = ?", subject.id());
            }
            case LEAD -> {
                jdbcTemplate.update("UPDATE deals SET source_lead_id = NULL WHERE source_lead_id = ?", subject.id());
            }
        }
    }

    private void deleteFacts(String subjectType, String numericId, String uuid) {
        jdbcTemplate.update(
                """
                DELETE FROM crm_fact_evidence
                WHERE fact_id IN (
                    SELECT id FROM crm_fact
                    WHERE subject_type = ? AND subject_id IN (?, ?)
                )
                """,
                subjectType,
                numericId,
                uuid
        );
        jdbcTemplate.update(
                "DELETE FROM crm_fact WHERE subject_type = ? AND subject_id IN (?, ?)",
                subjectType,
                numericId,
                uuid
        );
    }

    private int deleteSubjectWithHoldGuard(String tenantId, RetentionRecordType type, PurgeSubject subject) {
        String table = RecordArchiveService.tableName(type);
        if (subject.parentOrganizationUuid() != null && !subject.parentOrganizationUuid().isBlank()) {
            return jdbcTemplate.update(
                    "DELETE FROM " + table + " WHERE id = ? "
                            + "AND NOT EXISTS (SELECT 1 FROM legal_hold lh "
                            + "WHERE lh.tenant = ? AND lh.record_type = ? AND lh.record_id = ? AND lh.released_at IS NULL) "
                            + "AND NOT EXISTS (SELECT 1 FROM legal_hold lh2 "
                            + "WHERE lh2.tenant = ? AND lh2.record_type = 'ORGANIZATION' AND lh2.record_id = ? AND lh2.released_at IS NULL)",
                    subject.id(),
                    tenantId,
                    type.name(),
                    subject.uuid(),
                    tenantId,
                    subject.parentOrganizationUuid()
            );
        }
        return jdbcTemplate.update(
                "DELETE FROM " + table + " WHERE id = ? "
                        + "AND NOT EXISTS (SELECT 1 FROM legal_hold lh "
                        + "WHERE lh.tenant = ? AND lh.record_type = ? AND lh.record_id = ? AND lh.released_at IS NULL)",
                subject.id(),
                tenantId,
                type.name(),
                subject.uuid()
        );
    }

    private PurgeSubject loadSubject(RetentionRecordType type, String rawRecordId) {
        String key = rawRecordId == null ? "" : rawRecordId.strip();
        Long numericId = RecordArchiveService.parseLongOrNull(key);
        String sql = switch (type) {
            case CONTACT -> """
                    SELECT c.id, c.uuid, c.archived_at, c.email, NULL::VARCHAR AS website_domain,
                           NULL::VARCHAR AS website, o.uuid AS parent_org_uuid
                    FROM contacts c
                    LEFT JOIN organizations o ON o.id = c.organization_id
                    """ + " WHERE " + (numericId != null ? "c.uuid = ? OR c.id = ?" : "c.uuid = ?") + " LIMIT 1";
            case ORGANIZATION -> """
                    SELECT o.id, o.uuid, o.archived_at, NULL::VARCHAR AS email, o.website_domain,
                           o.website, NULL::VARCHAR AS parent_org_uuid
                    FROM organizations o
                    """ + " WHERE " + (numericId != null ? "o.uuid = ? OR o.id = ?" : "o.uuid = ?") + " LIMIT 1";
            case DEAL -> """
                    SELECT d.id, d.uuid, d.archived_at, NULL::VARCHAR AS email, NULL::VARCHAR AS website_domain,
                           NULL::VARCHAR AS website, o.uuid AS parent_org_uuid
                    FROM deals d
                    LEFT JOIN organizations o ON o.id = d.organization_id
                    """ + " WHERE " + (numericId != null ? "d.uuid = ? OR d.id = ?" : "d.uuid = ?") + " LIMIT 1";
            case LEAD -> """
                    SELECT l.id, l.uuid, l.archived_at, NULL::VARCHAR AS email, NULL::VARCHAR AS website_domain,
                           NULL::VARCHAR AS website, o.uuid AS parent_org_uuid
                    FROM leads l
                    LEFT JOIN organizations o ON o.id = l.organization_id
                    """ + " WHERE " + (numericId != null ? "l.uuid = ? OR l.id = ?" : "l.uuid = ?") + " LIMIT 1";
        };
        List<PurgeSubject> rows = numericId != null
                ? jdbcTemplate.query(sql, (rs, rowNum) -> mapSubject(rs), key, numericId)
                : jdbcTemplate.query(sql, (rs, rowNum) -> mapSubject(rs), key);
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException(type.name(), rawRecordId);
        }
        return rows.getFirst();
    }

    private static PurgeSubject mapSubject(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp archivedTs = rs.getTimestamp("archived_at");
        return new PurgeSubject(
                rs.getLong("id"),
                rs.getString("uuid"),
                archivedTs == null ? null : archivedTs.toInstant(),
                rs.getString("email"),
                rs.getString("website_domain"),
                rs.getString("website"),
                rs.getString("parent_org_uuid")
        );
    }

    private void evictCache(RetentionRecordType type, Long id) {
        CacheManager manager = cacheManagerProvider.getIfAvailable();
        if (manager == null) {
            return;
        }
        Cache cache = manager.getCache(RecordArchiveService.cacheName(type));
        if (cache != null) {
            cache.evict(id);
        }
    }

    private record PurgeSubject(
            Long id,
            String uuid,
            Instant archivedAt,
            String email,
            String websiteDomain,
            String website,
            String parentOrganizationUuid
    ) {
    }
}
