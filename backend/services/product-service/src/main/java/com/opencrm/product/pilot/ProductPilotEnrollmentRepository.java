package com.opencrm.product.pilot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductPilotEnrollmentRepository extends JpaRepository<ProductPilotEnrollment, Long> {

    List<ProductPilotEnrollment> findByTenantIdAndProposalIdAndDeletedFalse(String tenantId, Long proposalId);
}
