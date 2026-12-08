package com.opencrm.product.relationship;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Append-only repository for {@link ProductRelationshipDisputeAudit}.
 */
@Repository
public interface ProductRelationshipDisputeAuditRepository
        extends JpaRepository<ProductRelationshipDisputeAudit, Long> {

    @Query("SELECT a FROM ProductRelationshipDisputeAudit a WHERE a.relationshipId = :relationshipId "
            + "AND ((:tenantId IS NULL AND a.tenantId IS NULL) OR a.tenantId = :tenantId) "
            + "ORDER BY a.createdAt ASC, a.id ASC")
    List<ProductRelationshipDisputeAudit> findAuditTrail(@Param("relationshipId") Long relationshipId,
                                                         @Param("tenantId") String tenantId);
}
