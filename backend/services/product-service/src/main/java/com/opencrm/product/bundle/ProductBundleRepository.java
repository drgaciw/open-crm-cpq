package com.opencrm.product.bundle;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductBundleRepository extends JpaRepository<ProductBundle, Long> {

    Optional<ProductBundle> findByIdAndDeletedFalse(Long id);

    Optional<ProductBundle> findByUuidAndDeletedFalse(String uuid);

    List<ProductBundle> findByProductIdAndDeletedFalse(Long productId);

    /** Bundles whose parent product belongs to the tenant; a null tenant matches only products without one. */
    @Query("SELECT b FROM ProductBundle b WHERE b.deleted = false AND b.productId IN ("
           + "SELECT p.id FROM Product p WHERE p.deleted = false AND "
           + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId))")
    Page<ProductBundle> findByTenantIdAndDeletedFalse(@Param("tenantId") String tenantId, Pageable pageable);

    Page<ProductBundle> findByStatusAndDeletedFalse(String status, Pageable pageable);
}
