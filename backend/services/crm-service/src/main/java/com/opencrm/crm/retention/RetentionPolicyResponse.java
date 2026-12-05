package com.opencrm.crm.retention;

import java.time.Instant;

/** The effective retention window for one record type in the caller's tenant. */
public record RetentionPolicyResponse(
        RetentionRecordType recordType,
        int retentionDays,
        Source source,
        Instant updatedAt,
        String updatedBy) {

    /** Whether the tenant configured the window or the ADR-033 D-02 default applies. */
    public enum Source {
        CONFIGURED,
        DEFAULT
    }
}
