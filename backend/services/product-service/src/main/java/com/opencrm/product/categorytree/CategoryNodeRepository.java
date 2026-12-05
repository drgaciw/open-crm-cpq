package com.opencrm.product.categorytree;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CategoryNodeRepository extends JpaRepository<CategoryNode, Long> {

    Optional<CategoryNode> findByIdAndDeletedFalse(Long id);

    /** A tenant's live nodes, by name. A null tenant matches only nodes that have none. */
    @Query("SELECT n FROM CategoryNode n WHERE n.deleted = false AND "
           + "((:tenantId IS NULL AND n.tenantId IS NULL) OR n.tenantId = :tenantId) "
           + "ORDER BY n.name, n.id")
    List<CategoryNode> findAllOfTenant(@Param("tenantId") String tenantId);
}
