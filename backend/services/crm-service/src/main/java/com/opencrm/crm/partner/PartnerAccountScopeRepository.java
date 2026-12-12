package com.opencrm.crm.partner;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant-scoped repository for {@link PartnerAccountScope} (DRG-496).
 */
public interface PartnerAccountScopeRepository extends JpaRepository<PartnerAccountScope, UUID> {

    boolean existsByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(
            String tenantId, UUID partnerAccountId, Long customerOrganizationId);

    Optional<PartnerAccountScope> findByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(
            String tenantId, UUID partnerAccountId, Long customerOrganizationId);

    List<PartnerAccountScope> findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(
            String tenantId, UUID partnerAccountId);
}
