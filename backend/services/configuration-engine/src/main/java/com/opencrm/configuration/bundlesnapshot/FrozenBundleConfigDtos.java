package com.opencrm.configuration.bundlesnapshot;

import java.util.List;
import java.util.Map;

/**
 * DTOs for DRG-420 (A3.1) frozen multi-level bundle configuration pinning, reopen/convert, and non-mutating
 * release upgrade previews inside {@code configuration-engine}.
 */
public final class FrozenBundleConfigDtos {

    private FrozenBundleConfigDtos() {
    }

    public record FrozenBundleLine(
            String sku,
            String componentVersion,
            int effectiveQuantity,
            boolean required,
            int minQuantity,
            int maxQuantity) {
    }

    public record FrozenBundleStructure(
            String releaseVersion,
            Long rootProductId,
            String rootSku,
            String structureDigest,
            List<FrozenBundleLine> flattenedLines) {
    }

    public record PinnedBundleConfiguration(
            String sessionKey,
            String catalogVersion,
            String ruleSetVersion,
            Map<String, String> selections,
            Map<String, Integer> effectiveQuantities,
            String configurationHash,
            String structureDigest) {
    }

    public record BundleQuantityDelta(
            String sku,
            int previousQuantity,
            int targetQuantity,
            int delta) {
    }

    public record BundleUpgradePreviewDto(
            String sourceCatalogVersion,
            String targetCatalogVersion,
            String sourceConfigurationHash,
            String targetConfigurationHash,
            boolean sourceMutated,
            List<BundleQuantityDelta> quantityDeltas) {
    }
}
