package com.opencrm.product.bundlesnapshot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FrozenBundleSnapshotRepository extends JpaRepository<FrozenBundleSnapshot, Long> {

    Optional<FrozenBundleSnapshot> findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(
            String tenantId, String releaseVersion, Long rootProductId);
}
