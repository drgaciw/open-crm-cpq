package com.opencrm.product.modelversion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ModelVersionActivationRepository extends JpaRepository<ModelVersionActivation, Long> {

    @Query("SELECT a FROM ModelVersionActivation a WHERE a.deleted = false AND a.artefactType = :type "
            + "AND a.artefactKey = :key AND a.environment = :environment AND "
            + "((:tenantId IS NULL AND a.tenantId IS NULL) OR a.tenantId = :tenantId) ORDER BY a.id DESC")
    List<ModelVersionActivation> findAllNewestFirst(@Param("tenantId") String tenantId,
                                                    @Param("type") ArtefactType type,
                                                    @Param("key") String key,
                                                    @Param("environment") String environment);

    /** The newest activation is the live one. */
    default Optional<ModelVersionActivation> findLatest(String tenantId, ArtefactType type, String key,
                                                        String environment) {
        return findAllNewestFirst(tenantId, type, key, environment).stream().findFirst();
    }
}
