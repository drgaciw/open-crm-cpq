package com.opencrm.product.launchreadiness;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LaunchReadinessVerdictRepository extends JpaRepository<LaunchReadinessVerdict, Long> {

    List<LaunchReadinessVerdict> findByTenantIdAndReleaseIdOrderByRecordedAtAsc(String tenantId, String releaseId);

    List<LaunchReadinessVerdict> findByTenantIdAndReleaseIdAndReleaseDigestAndScopeKeyOrderByRecordedAtAsc(
            String tenantId, String releaseId, String releaseDigest, String scopeKey);
}
