package com.opencrm.crm.api;

/**
 * Shared-kernel read port for BC-19-04 contact consent checks (DRG-308 / DRG-521).
 *
 * <p>Allows {@code ENGAGEMENT} mailbox ingestion to verify contact consent without creating a
 * direct cross-module dependency on {@code RECORDS} ({@code com.opencrm.crm.consent}).
 */
public interface ContactConsentPort {

    /**
     * Returns {@code true} when the newest BC-19-04 consent row for {@code (tenant, contactId, purpose)}
     * has status {@code GRANTED}. Missing or revoked consent returns {@code false}.
     */
    boolean isGranted(long contactId, String purpose, String tenant);
}
