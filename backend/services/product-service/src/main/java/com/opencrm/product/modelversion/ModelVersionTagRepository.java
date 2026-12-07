package com.opencrm.product.modelversion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ModelVersionTagRepository extends JpaRepository<ModelVersionTag, Long> {

    @Query("SELECT COUNT(t) > 0 FROM ModelVersionTag t WHERE t.deleted = false AND t.artefactType = :type "
            + "AND t.artefactKey = :key AND t.tag = :tag AND "
            + "((:tenantId IS NULL AND t.tenantId IS NULL) OR t.tenantId = :tenantId)")
    boolean exists(@Param("tenantId") String tenantId, @Param("type") ArtefactType type,
                   @Param("key") String key, @Param("tag") String tag);

    @Query("SELECT t.tag FROM ModelVersionTag t WHERE t.deleted = false AND t.modelVersionId = :versionId "
            + "ORDER BY t.id ASC")
    List<String> findTagsOf(@Param("versionId") Long versionId);
}
