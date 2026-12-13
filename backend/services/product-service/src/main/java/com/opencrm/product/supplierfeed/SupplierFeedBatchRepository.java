package com.opencrm.product.supplierfeed;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SupplierFeedBatchRepository extends JpaRepository<SupplierFeedBatch, Long> {

    Optional<SupplierFeedBatch> findByTenantIdAndSourceAndIdempotencyKeyAndDeletedFalse(
            String tenantId, String source, String idempotencyKey);
}
