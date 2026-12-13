package com.opencrm.product.sellpermission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProductSellPermissionRepository extends JpaRepository<ProductSellPermission, Long> {

    Optional<ProductSellPermission> findByTenantIdAndProductIdAndDeletedFalse(String tenantId, Long productId);

    List<ProductSellPermission> findByTenantIdAndProductIdInAndDeletedFalse(String tenantId, Collection<Long> productIds);
}
