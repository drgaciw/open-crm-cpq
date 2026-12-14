package com.opencrm.product.impact;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductChangeImpactPreviewRepository extends JpaRepository<ProductChangeImpactPreview, Long> {

    List<ProductChangeImpactPreview> findByTenantIdAndTargetSkuAndDeletedFalseOrderByEvaluatedAtDesc(
            String tenantId, String targetSku);
}
