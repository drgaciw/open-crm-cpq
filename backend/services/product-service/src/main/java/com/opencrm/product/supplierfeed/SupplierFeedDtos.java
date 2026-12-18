package com.opencrm.product.supplierfeed;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DTOs for DRG-1066 (N4.1..N4.2) supplier feed staging preview, field ownership, stale revision checks,
 * and atomic idempotent draft apply.
 */
public final class SupplierFeedDtos {

    private SupplierFeedDtos() {
    }

    public enum FeedOperation {
        INSERT,
        REVISE,
        RETIRE
    }

    public enum FieldOwnership {
        SUPPLIER_OWNED,
        LOCALLY_OWNED
    }

    public record SupplierFeedRow(
            int rowNumber,
            String sku,
            FeedOperation operation,
            String description,
            String unit,
            String componentSku,
            String baseRevision,
            Map<String, String> attributes) {
    }

    public record SupplierFeedRequest(
            String tenantId,
            String source,
            String externalId,
            String revision,
            String idempotencyKey,
            List<SupplierFeedRow> rows) {
    }

    public record ExistingProductRecord(
            String sku,
            String localDescription,
            String currentRevision,
            boolean active) {
    }

    public record ExistingCatalogState(
            Map<String, ExistingProductRecord> existingBySku,
            Set<String> ambiguousSkus,
            Set<String> validComponentSkus,
            Map<String, FieldOwnership> fieldOwnership) {
    }

    public record RowValidationError(
            int rowNumber,
            String sku,
            String fieldName,
            String errorCode,
            String detail) {
    }

    public record FieldOwnershipConflict(
            int rowNumber,
            String sku,
            String fieldName,
            String supplierProposedValue,
            String preservedLocalValue) {
    }

    public record FeedPreviewResultDto(
            String source,
            String externalId,
            String revision,
            int totalRows,
            int validRows,
            int errorCount,
            int insertCount,
            int reviseCount,
            int retireCount,
            int liveCatalogWrites,
            int autoMergedCount,
            List<RowValidationError> errors,
            List<FieldOwnershipConflict> ownershipConflicts,
            List<String> preservedOmittedActiveSkus) {
    }

    public record FeedApplyResultDto(
            Long batchId,
            String draftId,
            String idempotencyKey,
            boolean idempotentReplay,
            int appliedChangeCount,
            int liveCatalogWrites,
            List<FieldOwnershipConflict> ownershipConflicts,
            List<String> preservedOmittedActiveSkus) {
    }

    public record StageAndEvaluatePayload(
            SupplierFeedRequest feed,
            ExistingCatalogState catalogState) {
    }
}
