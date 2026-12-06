package com.opencrm.crm.retention;

import java.time.Instant;

/**
 * One record a purge is considering. {@code archivedAt} is when it entered ARCHIVED (ADR-033 D-01); null means it is
 * still active. The caller supplies it: CRM tables have no {@code archived_at} column yet (see the DRG-313 brief).
 */
public record RetentionCandidate(RetentionRecordType recordType, String recordId, Instant archivedAt) {
}
