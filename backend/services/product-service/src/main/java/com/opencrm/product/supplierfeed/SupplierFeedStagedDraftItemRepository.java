package com.opencrm.product.supplierfeed;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SupplierFeedStagedDraftItemRepository extends JpaRepository<SupplierFeedStagedDraftItem, Long> {

    List<SupplierFeedStagedDraftItem> findByTenantIdAndBatchIdAndDeletedFalseOrderByRowNumberAsc(
            String tenantId, Long batchId);
}
