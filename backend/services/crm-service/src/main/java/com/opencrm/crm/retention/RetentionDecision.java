package com.opencrm.crm.retention;

import java.time.Instant;

/** What retention says about one candidate. Only {@link Outcome#PURGE_ELIGIBLE} may ever be purged. */
public record RetentionDecision(
        RetentionRecordType recordType,
        String recordId,
        Outcome outcome,
        Instant purgeDueAt) {

    public enum Outcome {
        /** Archived, past its window and not held. */
        PURGE_ELIGIBLE,
        /** Archived but still inside its window. */
        RETAINED,
        /** An active legal hold names it. Excluded from purge whatever its age. */
        LEGAL_HOLD,
        /** Not archived, so retention does not apply. */
        NOT_ARCHIVED
    }
}
