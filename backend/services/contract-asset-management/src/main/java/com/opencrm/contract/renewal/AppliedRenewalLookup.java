package com.opencrm.contract.renewal;

import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Read-only JPA lookup detecting whether an {@code APPLIED} {@code RENEW} amendment document already exists
 * for a contract on the target renewal effective date (first-renewal-uplift-once guard, DRG-567 / L6-R03).
 */
@Component
class AppliedRenewalLookup {

    @PersistenceContext
    private EntityManager entityManager;

    AppliedRenewalLookup() {
    }

    AppliedRenewalLookup(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    boolean hasAppliedRenewalForEffectiveDate(UUID tenantId, UUID contractId, LocalDate effectiveDate) {
        if (entityManager == null || tenantId == null || contractId == null || effectiveDate == null) {
            return false;
        }
        Long count = entityManager.createQuery("""
                        SELECT COUNT(d) FROM AmendmentDocument d
                        WHERE d.tenantId = :tenantId
                          AND d.contractId = :contractId
                          AND d.intent = :intent
                          AND d.status = :status
                          AND d.deleted = false
                          AND d.contractEffectiveDate = :effectiveDate
                        """, Long.class)
                .setParameter("tenantId", tenantId)
                .setParameter("contractId", contractId)
                .setParameter("intent", AmendmentIntent.RENEW)
                .setParameter("status", AmendmentDocumentStatus.APPLIED)
                .setParameter("effectiveDate", effectiveDate)
                .getSingleResult();
        return count != null && count > 0L;
    }
}
