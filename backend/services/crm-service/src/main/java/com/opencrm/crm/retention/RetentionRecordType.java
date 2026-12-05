package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.Locale;

/**
 * The CRM records a retention window and a legal hold can name (DRG-313 / BC-20-05): the soft-deletable CRM
 * aggregates that ADR-033 D-01 moves from ACTIVE to ARCHIVED.
 *
 * <p>The audit trail ({@code audit_entries}) is deliberately not a value. It is hash-chained and append-only
 * (DRG-309), so it is never a retention subject and nothing here can make it purgeable.
 */
public enum RetentionRecordType {
    CONTACT,
    ORGANIZATION,
    DEAL,
    LEAD;

    /** Case-insensitive parse with a stable 400 for anything that is not a CRM retention subject. */
    public static RetentionRecordType parse(String raw) {
        if (raw != null && !raw.isBlank()) {
            String normalized = raw.strip().toUpperCase(Locale.ROOT);
            for (RetentionRecordType type : values()) {
                if (type.name().equals(normalized)) {
                    return type;
                }
            }
        }
        throw new BusinessException(
                "Retention applies to CONTACT, ORGANIZATION, DEAL and LEAD records only",
                HttpStatus.BAD_REQUEST,
                "RETENTION_RECORD_TYPE_UNSUPPORTED");
    }
}
