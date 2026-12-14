package com.opencrm.crm.fact;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Logs {@link FactAuditEntry} until the BC-20-01 audit trail can persist each decision.
 */
@Slf4j
@Component
public class LoggingFactDecisionAudit implements FactDecisionAudit {

    @Override
    public void record(FactAuditEntry entry) {
        log.info(
                "Fact decision pending BC-20-01 audit trail: tenant={} subject={}:{} field={} fact={} action={} actor={}",
                entry.tenantId(),
                entry.subjectType(),
                entry.subjectId(),
                entry.fieldKey(),
                entry.factId(),
                entry.action(),
                entry.actorId());
    }
}
