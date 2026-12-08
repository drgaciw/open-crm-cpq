package com.opencrm.product.relationship;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Tenant-scoped repository for {@link ProductRelationship}. A null tenant matches only null-tenant rows.
 */
@Repository
public interface ProductRelationshipRepository extends JpaRepository<ProductRelationship, Long> {

    @Query("SELECT r FROM ProductRelationship r WHERE r.deleted = false AND r.id = :id AND "
            + "((:tenantId IS NULL AND r.tenantId IS NULL) OR r.tenantId = :tenantId)")
    Optional<ProductRelationship> findOwned(@Param("id") Long id, @Param("tenantId") String tenantId);

    @Query("SELECT MAX(r.relationshipVersion) FROM ProductRelationship r WHERE r.deleted = false "
            + "AND r.sourceSku = :sourceSku AND r.targetSku = :targetSku AND r.relationshipType = :type "
            + "AND ((:tenantId IS NULL AND r.tenantId IS NULL) OR r.tenantId = :tenantId)")
    Optional<Integer> findMaxVersion(@Param("tenantId") String tenantId,
                                     @Param("sourceSku") String sourceSku,
                                     @Param("targetSku") String targetSku,
                                     @Param("type") ProductRelationshipType type);

    @Query("SELECT COUNT(r) > 0 FROM ProductRelationship r WHERE r.deleted = false "
            + "AND r.sourceSku = :sourceSku AND r.targetSku = :targetSku AND r.relationshipType = :type "
            + "AND r.relationshipVersion = :version "
            + "AND ((:tenantId IS NULL AND r.tenantId IS NULL) OR r.tenantId = :tenantId)")
    boolean existsVersion(@Param("tenantId") String tenantId,
                          @Param("sourceSku") String sourceSku,
                          @Param("targetSku") String targetSku,
                          @Param("type") ProductRelationshipType type,
                          @Param("version") Integer version);

    @Query("SELECT r FROM ProductRelationship r WHERE r.deleted = false "
            + "AND r.sourceSku = :sourceSku AND r.targetSku = :targetSku AND r.relationshipType = :type "
            + "AND ((:tenantId IS NULL AND r.tenantId IS NULL) OR r.tenantId = :tenantId) "
            + "ORDER BY r.relationshipVersion DESC")
    List<ProductRelationship> findVersions(@Param("tenantId") String tenantId,
                                           @Param("sourceSku") String sourceSku,
                                           @Param("targetSku") String targetSku,
                                           @Param("type") ProductRelationshipType type);

    @Query("SELECT r FROM ProductRelationship r WHERE r.deleted = false "
            + "AND ((:tenantId IS NULL AND r.tenantId IS NULL) OR r.tenantId = :tenantId) "
            + "AND (:sourceSku IS NULL OR r.sourceSku = :sourceSku) "
            + "AND (:type IS NULL OR r.relationshipType = :type) "
            + "ORDER BY r.sourceSku ASC, r.targetSku ASC, r.relationshipType ASC, r.relationshipVersion DESC")
    List<ProductRelationship> findByTenantFiltered(@Param("tenantId") String tenantId,
                                                   @Param("sourceSku") String sourceSku,
                                                   @Param("type") ProductRelationshipType type);
}
