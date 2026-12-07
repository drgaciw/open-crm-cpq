package com.opencrm.contract.renewal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-scoped persistence for {@link RenewalOpportunity} (DRG-462 / BC-07-05). */
public interface RenewalOpportunityRepository extends JpaRepository<RenewalOpportunity, UUID> {

    Optional<RenewalOpportunity> findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
            UUID tenantId, UUID contractId, LocalDate currentEndDate, RenewalOpportunityStatus status);

    List<RenewalOpportunity> findByTenantIdAndContractIdInAndStatus(
            UUID tenantId, Collection<UUID> contractIds, RenewalOpportunityStatus status);

    Optional<RenewalOpportunity> findByIdAndTenantId(UUID id, UUID tenantId);
}
