package com.opencrm.crm.deal.registration;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Read-only account existence check for {@link DealRegistrationService} without crossing the
 * ACCOUNTS module repository boundary.
 */
@FunctionalInterface
public interface DealRegistrationAccountLookup {

    boolean existsActiveAccount(Long accountId);

    @Component
    @RequiredArgsConstructor
    class JpaDealRegistrationAccountLookup implements DealRegistrationAccountLookup {

        private final EntityManager entityManager;

        @Override
        public boolean existsActiveAccount(Long accountId) {
            if (accountId == null) {
                return false;
            }
            Long count = entityManager.createQuery(
                            "SELECT COUNT(o) FROM Organization o WHERE o.id = :id AND o.deleted = false",
                            Long.class)
                    .setParameter("id", accountId)
                    .getSingleResult();
            return count != null && count > 0L;
        }
    }
}
