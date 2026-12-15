package com.opencrm.product.familyoffer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductSellableVariantRepository extends JpaRepository<ProductSellableVariant, Long> {

    Optional<ProductSellableVariant> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    Optional<ProductSellableVariant> findByTenantIdAndSkuAndDeletedFalse(String tenantId, String sku);

    Optional<ProductSellableVariant> findByTenantIdAndFamilyIdAndAxisSignatureAndDeletedFalse(
            String tenantId, Long familyId, String axisSignature);
}
