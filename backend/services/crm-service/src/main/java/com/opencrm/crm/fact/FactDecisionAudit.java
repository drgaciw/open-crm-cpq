package com.opencrm.crm.fact;

/**
 * Accept, dismiss, and automatic apply notify this port.
 * BC-20-01 can replace the logging bean with a persistent audit trail without changing callers.
 */
public interface FactDecisionAudit {

    void record(FactAuditEntry entry);
}
