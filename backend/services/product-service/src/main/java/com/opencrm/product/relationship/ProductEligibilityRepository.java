package com.opencrm.product.relationship;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

/**
 * Tenant-scoped repository for {@link ProductEligibility}.
 */
@Repository
public interface ProductEligibilityRepository extends JpaRepository<ProductEligibility, Long> {

    @Query("SELECT e FROM ProductEligibility e WHERE e.deleted = false "
            + "AND e.sku = :sku AND e.lifecycleAction = :action "
            + "AND e.effectiveFrom <= :effectiveDate "
            + "AND (e.effectiveTo IS NULL OR e.effectiveTo >= :effectiveDate) "
            + "AND ((:tenantId IS NULL AND e.tenantId IS NULL) OR e.tenantId = :tenantId) "
            + "ORDER BY e.effectiveFrom DESC, e.id DESC")
    List<ProductEligibility> findEffectiveRules(@Param("tenantId") String tenantId,
                                                @Param("sku") String sku,
                                                @Param("action") LifecycleAction action,
                                                @Param("effectiveDate") LocalDate effectiveDate);

    @Query("SELECT e FROM ProductEligibility e WHERE e.deleted = false "
            + "AND ((:tenantId IS NULL AND e.tenantId IS NULL) OR e.tenantId = :tenantId) "
            + "AND (:sku IS NULL OR e.sku = :sku) "
            + "AND (:action IS NULL OR e.lifecycleAction = :action) "
            + "ORDER BY e.sku ASC, e.lifecycleAction ASC, e.effectiveFrom DESC, e.id DESC")
    List<ProductEligibility> findByTenantFiltered(@Param("tenantId") String tenantId,
                                                  @Param("sku") String sku,
                                                  @Param("action") LifecycleAction action);
}
