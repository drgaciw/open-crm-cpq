package com.opencrm.crm.retention;

import java.time.Instant;

/** One legal hold as the API returns it. The tenant is implied by the token and is not echoed. */
public record LegalHoldResponse(
        String holdId,
        RetentionRecordType recordType,
        String recordId,
        String reason,
        String placedBy,
        Instant placedAt,
        boolean active,
        String releasedBy,
        Instant releasedAt,
        String releaseReason) {

    static LegalHoldResponse of(LegalHoldStore.HoldRow row) {
        return new LegalHoldResponse(row.holdId(), row.recordType(), row.recordId(), row.reason(), row.placedBy(),
                row.placedAt(), row.active(), row.releasedBy(), row.releasedAt(), row.releaseReason());
    }
}
