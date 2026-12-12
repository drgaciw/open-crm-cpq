package com.opencrm.product.impact;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReleaseReadinessDiscrepancyRepository extends JpaRepository<ReleaseReadinessDiscrepancy, Long> {

    List<ReleaseReadinessDiscrepancy> findByTenantIdAndReleaseIdAndDeletedFalse(String tenantId, String releaseId);
}
