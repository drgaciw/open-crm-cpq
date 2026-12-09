package com.opencrm.contract.surrender;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for {@link PerpetualLicenceSurrender}.
 */
public interface PerpetualLicenceSurrenderRepository extends JpaRepository<PerpetualLicenceSurrender, UUID> {

    Optional<PerpetualLicenceSurrender> findByTenantIdAndDocumentIdAndSourceLineId(
            UUID tenantId, UUID documentId, UUID sourceLineId);

    Optional<PerpetualLicenceSurrender> findByIdAndTenantId(UUID id, UUID tenantId);
}
