package com.opencrm.product.adoption;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductAdoptionReviewProposalRepository extends JpaRepository<ProductAdoptionReviewProposal, Long> {

    Optional<ProductAdoptionReviewProposal> findByTenantIdAndDedupKeyAndDeletedFalse(String tenantId, String dedupKey);
}
