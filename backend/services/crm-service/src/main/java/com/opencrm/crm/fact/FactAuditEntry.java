package com.opencrm.crm.fact;

import java.time.Instant;

/**
 * One accept, dismiss, or automatic apply. The value is omitted: it may be an email.
 * <p>
 * The BC-20-01 audit trail will consume this entry through {@link FactDecisionAudit}.
 * Until then, {@link LoggingFactDecisionAudit} records the decision in the service log.
 */
public record FactAuditEntry(
        String tenantId,
        FactSubjectType subjectType,
        String subjectId,
        Long factId,
        String fieldKey,
        FactStatus action,
        String actorId,
        Instant at
) {
}
