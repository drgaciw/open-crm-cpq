package com.opencrm.product.pilot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductProposalRepository extends JpaRepository<ProductProposal, Long> {

    Optional<ProductProposal> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    Optional<ProductProposal> findByTenantIdAndCapabilityKeyAndDeletedFalse(String tenantId, String capabilityKey);
}
