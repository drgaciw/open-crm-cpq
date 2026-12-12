package com.opencrm.crm.partner;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant-scoped repository for {@link PartnerAccount} (DRG-496).
 */
public interface PartnerAccountRepository extends JpaRepository<PartnerAccount, UUID> {

    boolean existsByTenantIdAndOrganizationId(String tenantId, Long organizationId);

    Optional<PartnerAccount> findByIdAndTenantId(UUID id, String tenantId);

    @Query("""
            SELECT p FROM PartnerAccount p
            WHERE p.tenantId = :tenantId
              AND (:status IS NULL OR p.status = :status)
            ORDER BY p.onboardedAt DESC, p.id ASC
            """)
    List<PartnerAccount> findScoped(
            @Param("tenantId") String tenantId,
            @Param("status") PartnerStatus status);
}
