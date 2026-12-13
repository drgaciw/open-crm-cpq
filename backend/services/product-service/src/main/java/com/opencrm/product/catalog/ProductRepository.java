package com.opencrm.product.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findByIdAndDeletedFalse(Long id);

    Optional<Product> findByUuidAndDeletedFalse(String uuid);

    /**
     * DRG-418: SKU is unique per tenant, not globally. {@code tenantId} may be null (service tokens, dev mode,
     * rows from before tenant scoping); Postgres and JPQL both treat {@code null = null} as unknown, so the
     * null-tenant bucket is matched explicitly rather than with a plain equality.
     */
    @Query("SELECT p FROM Product p WHERE p.deleted = false AND p.sku = :sku AND "
           + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId)")
    Optional<Product> findByTenantIdAndSkuAndDeletedFalse(@Param("tenantId") String tenantId, @Param("sku") String sku);

    /**
     * DRG-988: list and search are scoped to the caller's tenant, null-tenant callers matching only null-tenant
     * rows, the same rule as {@link #findByTenantIdAndSkuAndDeletedFalse}. A null filter means "any".
     */
    @Query("SELECT p FROM Product p WHERE p.deleted = false AND "
           + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId) AND "
           + "(:productType IS NULL OR p.productType = :productType) AND "
           + "(:category IS NULL OR p.category = :category) AND "
           + "(:status IS NULL OR p.status = :status)")
    Page<Product> listByTenant(@Param("tenantId") String tenantId,
                               @Param("productType") ProductType productType,
                               @Param("category") ProductCategory category,
                               @Param("status") ProductStatus status,
                               Pageable pageable);

    /** Text search; a null filter means "any" (DRG-754: filters apply to every page). */
    @Query("SELECT p FROM Product p WHERE p.deleted = false AND " +
           "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId) AND " +
           "(LOWER(p.name) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
           "LOWER(p.sku) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
           "LOWER(p.description) LIKE LOWER(CONCAT('%', :query, '%'))) AND " +
           "(:productType IS NULL OR p.productType = :productType) AND " +
           "(:category IS NULL OR p.category = :category) AND " +
           "(:status IS NULL OR p.status = :status)")
    Page<Product> search(@Param("tenantId") String tenantId,
                         @Param("query") String query,
                         @Param("productType") ProductType productType,
                         @Param("category") ProductCategory category,
                         @Param("status") ProductStatus status,
                         Pageable pageable);

    List<Product> findByIdInAndDeletedFalse(List<Long> ids);

    /** DRG-418: uniqueness check behind DefineProduct, scoped the same way as {@link #findByTenantIdAndSkuAndDeletedFalse}. */
    @Query("SELECT COUNT(p) > 0 FROM Product p WHERE p.deleted = false AND p.sku = :sku AND "
           + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId)")
    boolean existsByTenantIdAndSkuAndDeletedFalse(@Param("tenantId") String tenantId, @Param("sku") String sku);

    /**
     * DRG-421: live products eligible for PublishCatalog snapshot. Draft and retired definitions stay out of
     * seller-facing catalog versions; only ACTIVE and DEPRECATED are frozen.
     */
    @Query("SELECT p FROM Product p WHERE p.deleted = false AND p.status IN :statuses AND "
           + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId) "
           + "ORDER BY p.sku ASC")
    List<Product> findPublishableByTenantIdAndStatusIn(
            @Param("tenantId") String tenantId,
            @Param("statuses") List<ProductStatus> statuses);
}
