package com.opencrm.crm.api;

/**
 * Shared-kernel suppression lookup port (DRG-516 / ADR-033 D-04).
 *
 * <p>Allows CRM intake modules (ACCOUNTS, PIPELINE, RECORDS) to enforce tenant-scoped email and domain
 * suppression without crossing module dependency boundaries.</p>
 */
public interface ContactSuppressionPort {

    boolean isEmailSuppressed(String tenantId, String rawEmail);

    boolean isDomainSuppressed(String tenantId, String rawDomain);
}
