package com.opencrm.product.launchreadiness;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LaunchReadinessCheckEvidenceRepository extends JpaRepository<LaunchReadinessCheckEvidence, Long> {

    List<LaunchReadinessCheckEvidence> findByTenantIdAndReleaseIdOrderByRecordedAtAsc(
            String tenantId, String releaseId);
}
