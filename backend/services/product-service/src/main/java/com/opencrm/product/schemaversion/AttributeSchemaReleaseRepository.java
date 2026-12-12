package com.opencrm.product.schemaversion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AttributeSchemaReleaseRepository extends JpaRepository<AttributeSchemaRelease, Long> {

    List<AttributeSchemaRelease> findByTenantIdAndReleaseIdAndDeletedFalseOrderBySchemaVersionDesc(
            String tenantId, String releaseId);

    Optional<AttributeSchemaRelease> findByTenantIdAndReleaseIdAndSchemaVersionAndDeletedFalse(
            String tenantId, String releaseId, int schemaVersion);
}
