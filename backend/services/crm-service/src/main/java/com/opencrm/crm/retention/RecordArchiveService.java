package com.opencrm.crm.retention;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordArchiveResponse;
import com.opencrm.security.CurrentActor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Reversible archive and restore for CRM aggregate records (DRG-516 / ADR-033 D-01).
 *
 * <p>Archiving sets {@code archived_at}, {@code archived_by}, and {@code is_deleted = true} so the record
 * disappears from active default listings while remaining fully restorable until purged. Restoring clears
 * {@code archived_at} / {@code archived_by} and sets {@code is_deleted = false}.
 */
@Service
public class RecordArchiveService {

    private final JdbcTemplate jdbcTemplate;
    private final CurrentActor currentActor;
    private final Clock clock;
    private final ObjectProvider<CacheManager> cacheManagerProvider;

    public RecordArchiveService(
            JdbcTemplate jdbcTemplate,
            CurrentActor currentActor,
            Clock clock,
            ObjectProvider<CacheManager> cacheManagerProvider) {
        this.jdbcTemplate = jdbcTemplate;
        this.currentActor = currentActor;
        this.clock = clock;
        this.cacheManagerProvider = cacheManagerProvider;
    }

    @Transactional
    public RecordArchiveResponse archive(String tenantId, String rawRecordType, String recordId) {
        RetentionRecordType type = RetentionRecordType.parse(rawRecordType);
        String actor = RetentionActors.require(currentActor);
        ArchivedSubject subject = findSubject(type, recordId);

        if (subject.archivedAt() != null) {
            if (!subject.deleted()) {
                jdbcTemplate.update(
                        "UPDATE " + tableName(type) + " SET is_deleted = true, updated_at = ? WHERE id = ?",
                        Timestamp.from(clock.instant()),
                        subject.id()
                );
                evictCache(type, subject.id());
            }
            return new RecordArchiveResponse(
                    type.name(),
                    subject.uuid(),
                    "ARCHIVED",
                    subject.archivedAt(),
                    subject.archivedBy()
            );
        }

        Instant now = clock.instant();
        jdbcTemplate.update(
                "UPDATE " + tableName(type)
                        + " SET archived_at = ?, archived_by = ?, is_deleted = true, updated_at = ? WHERE id = ?",
                Timestamp.from(now),
                actor,
                Timestamp.from(now),
                subject.id()
        );
        evictCache(type, subject.id());
        return new RecordArchiveResponse(type.name(), subject.uuid(), "ARCHIVED", now, actor);
    }

    @Transactional
    public RecordArchiveResponse restore(String tenantId, String rawRecordType, String recordId) {
        RetentionRecordType type = RetentionRecordType.parse(rawRecordType);
        RetentionActors.require(currentActor);
        ArchivedSubject subject = findSubject(type, recordId);

        Instant now = clock.instant();
        jdbcTemplate.update(
                "UPDATE " + tableName(type)
                        + " SET archived_at = NULL, archived_by = NULL, is_deleted = false, updated_at = ? WHERE id = ?",
                Timestamp.from(now),
                subject.id()
        );
        evictCache(type, subject.id());
        return new RecordArchiveResponse(type.name(), subject.uuid(), "ACTIVE", null, null);
    }

    private ArchivedSubject findSubject(RetentionRecordType type, String rawRecordId) {
        String key = rawRecordId == null ? "" : rawRecordId.strip();
        String table = tableName(type);
        List<ArchivedSubject> rows;
        Long numericId = parseLongOrNull(key);
        if (numericId != null) {
            rows = jdbcTemplate.query(
                    "SELECT id, uuid, archived_at, archived_by, is_deleted FROM " + table
                            + " WHERE uuid = ? OR id = ? LIMIT 1",
                    (rs, rowNum) -> mapSubject(rs),
                    key,
                    numericId
            );
        } else {
            rows = jdbcTemplate.query(
                    "SELECT id, uuid, archived_at, archived_by, is_deleted FROM " + table
                            + " WHERE uuid = ? LIMIT 1",
                    (rs, rowNum) -> mapSubject(rs),
                    key
            );
        }
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException(type.name(), rawRecordId);
        }
        return rows.getFirst();
    }

    private static ArchivedSubject mapSubject(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp archivedTs = rs.getTimestamp("archived_at");
        return new ArchivedSubject(
                rs.getLong("id"),
                rs.getString("uuid"),
                archivedTs == null ? null : archivedTs.toInstant(),
                rs.getString("archived_by"),
                rs.getBoolean("is_deleted")
        );
    }

    private void evictCache(RetentionRecordType type, Long id) {
        CacheManager manager = cacheManagerProvider.getIfAvailable();
        if (manager == null) {
            return;
        }
        Cache cache = manager.getCache(cacheName(type));
        if (cache != null) {
            cache.evict(id);
        }
    }

    static String tableName(RetentionRecordType type) {
        return switch (type) {
            case CONTACT -> "contacts";
            case ORGANIZATION -> "organizations";
            case DEAL -> "deals";
            case LEAD -> "leads";
        };
    }

    static String cacheName(RetentionRecordType type) {
        return switch (type) {
            case CONTACT -> "contacts";
            case ORGANIZATION -> "organizations";
            case DEAL -> "deals";
            case LEAD -> "leads";
        };
    }

    static Long parseLongOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private record ArchivedSubject(
            Long id,
            String uuid,
            Instant archivedAt,
            String archivedBy,
            boolean deleted
    ) {
    }
}
