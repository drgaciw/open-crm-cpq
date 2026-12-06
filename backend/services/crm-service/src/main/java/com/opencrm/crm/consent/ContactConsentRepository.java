package com.opencrm.crm.consent;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Append-only access to {@code contact_consent}. Extends the bare {@link Repository} marker so no update or delete
 * method exists. Every finder takes the tenant.
 */
public interface ContactConsentRepository extends Repository<ContactConsent, Long> {

    ContactConsent save(ContactConsent consent);

    Optional<ContactConsent> findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(
            String tenantId, Long contactId, String purpose);

    List<ContactConsent> findByTenantIdAndContactIdOrderByIdDesc(String tenantId, Long contactId);
}
