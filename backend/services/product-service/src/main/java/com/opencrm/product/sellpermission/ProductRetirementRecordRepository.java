package com.opencrm.product.sellpermission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductRetirementRecordRepository extends JpaRepository<ProductRetirementRecord, Long> {

    Optional<ProductRetirementRecord> findByTenantIdAndProductId(String tenantId, Long productId);

    boolean existsByTenantIdAndSku(String tenantId, String sku);
}
