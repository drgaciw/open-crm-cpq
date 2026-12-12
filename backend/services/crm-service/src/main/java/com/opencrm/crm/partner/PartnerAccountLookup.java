package com.opencrm.crm.partner;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Read-only active organization lookup for {@link PartnerOnboardingService}.
 */
@FunctionalInterface
public interface PartnerAccountLookup {

    boolean existsActiveOrganization(Long organizationId);

    @Component
    @RequiredArgsConstructor
    class JpaPartnerAccountLookup implements PartnerAccountLookup {

        private final EntityManager entityManager;

        @Override
        public boolean existsActiveOrganization(Long organizationId) {
            if (organizationId == null) {
                return false;
            }
            Long count = entityManager.createQuery(
                            "SELECT COUNT(o) FROM Organization o WHERE o.id = :id AND o.deleted = false",
                            Long.class)
                    .setParameter("id", organizationId)
                    .getSingleResult();
            return count != null && count > 0L;
        }
    }
}
