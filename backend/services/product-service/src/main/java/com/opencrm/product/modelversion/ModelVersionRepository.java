package com.opencrm.product.modelversion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Every lookup is tenant scoped: a null tenant matches only null-tenant rows, the same interim rule as
 * {@code CatalogVersionRepository}. A foreign id is therefore indistinguishable from a missing one.
 */
@Repository
public interface ModelVersionRepository extends JpaRepository<ModelVersion, Long> {

    @Query("SELECT v FROM ModelVersion v WHERE v.deleted = false AND v.uuid = :uuid AND "
            + "((:tenantId IS NULL AND v.tenantId IS NULL) OR v.tenantId = :tenantId)")
    Optional<ModelVersion> findOwned(@Param("uuid") String uuid, @Param("tenantId") String tenantId);

    @Query("SELECT v FROM ModelVersion v WHERE v.deleted = false AND v.artefactType = :type "
            + "AND v.artefactKey = :key AND v.contentHash = :hash AND "
            + "((:tenantId IS NULL AND v.tenantId IS NULL) OR v.tenantId = :tenantId)")
    Optional<ModelVersion> findByContent(@Param("tenantId") String tenantId, @Param("type") ArtefactType type,
                                         @Param("key") String key, @Param("hash") String hash);

    @Query("SELECT COUNT(v) > 0 FROM ModelVersion v WHERE v.deleted = false AND v.artefactType = :type "
            + "AND v.artefactKey = :key AND "
            + "((:tenantId IS NULL AND v.tenantId IS NULL) OR v.tenantId = :tenantId)")
    boolean existsForArtefact(@Param("tenantId") String tenantId, @Param("type") ArtefactType type,
                              @Param("key") String key);
}
