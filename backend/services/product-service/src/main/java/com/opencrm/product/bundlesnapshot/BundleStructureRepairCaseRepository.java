package com.opencrm.product.bundlesnapshot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BundleStructureRepairCaseRepository extends JpaRepository<BundleStructureRepairCase, Long> {

    List<BundleStructureRepairCase> findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(
            String tenantId, String releaseVersion, Long rootProductId);
}
