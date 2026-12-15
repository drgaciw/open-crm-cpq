package com.opencrm.product.familyoffer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductFamilyRepository extends JpaRepository<ProductFamily, Long> {

    Optional<ProductFamily> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    Optional<ProductFamily> findByTenantIdAndFamilyCodeAndDeletedFalse(String tenantId, String familyCode);
}
