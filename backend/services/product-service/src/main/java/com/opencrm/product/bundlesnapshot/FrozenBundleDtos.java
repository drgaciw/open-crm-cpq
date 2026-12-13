package com.opencrm.product.bundlesnapshot;

import java.util.List;
import java.util.Map;

/**
 * DTOs for DRG-420 (A3.1..A3.3) immutable multi-level frozen bundle snapshots and historical repair cases.
 */
public final class FrozenBundleDtos {

    private FrozenBundleDtos() {
    }

    public enum BundleWritePath {
        CREATE,
        ADD_ITEM,
        IMPORT,
        COMPOSE
    }

    public record BundleNodeSpec(
            Long productId,
            String sku,
            String componentVersion,
            int quantity,
            boolean required,
            int minQuantity,
            int maxQuantity,
            int defaultQuantity,
            List<BundleNodeSpec> children) {
    }

    public record FreezeBundleSnapshotRequest(
            String releaseVersion,
            Long rootBundleId,
            BundleNodeSpec root) {
    }

    public record ResolvedFrozenNode(
            Long productId,
            String sku,
            String componentVersion,
            int level,
            int localQuantity,
            int effectiveQuantity,
            boolean required,
            int minQuantity,
            int maxQuantity,
            int defaultQuantity,
            List<ResolvedFrozenNode> children) {
    }

    public record FrozenBundleSnapshotDto(
            String releaseVersion,
            Long rootBundleId,
            Long rootProductId,
            String rootSku,
            int maxDepth,
            int totalNodeCount,
            Map<String, Integer> effectiveQuantitiesBySku,
            ResolvedFrozenNode root,
            String structureDigest) {
    }

    public record HistoricalResolutionRequest(
            String releaseVersion,
            Long rootProductId,
            String expectedComponentSku,
            String expectedRevision,
            String orderReference,
            Map<String, String> acceptedOrderEvidence) {
    }

    public record HistoricalStructureRepairCaseDto(
            String errorCode,
            String releaseVersion,
            Long rootProductId,
            String missingComponentSku,
            String missingRevision,
            String orderReference,
            boolean draftExpansionBlocked,
            boolean orderEvidencePreserved,
            String detail) {
    }

    public record HistoricalResolutionResult(
            boolean repairRequired,
            FrozenBundleSnapshotDto snapshot,
            HistoricalStructureRepairCaseDto repairCase,
            Map<String, String> preservedOrderEvidence) {
    }
}
