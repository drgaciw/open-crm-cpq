package com.opencrm.configuration.bundlesnapshot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.BundleQuantityDelta;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.BundleUpgradePreviewDto;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.FrozenBundleLine;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.FrozenBundleStructure;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.PinnedBundleConfiguration;
import com.opencrm.configuration.hash.ConfigurationHasher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * DRG-420 (A3.1): Pins configuration sessions against immutable frozen bundle snapshots so reopening or
 * converting an earlier release (e.g., {@code v7}) preserves selections, deterministic {@code configurationHash},
 * and exact effective quantities ({@code 6 C}), while explicit upgrade previews ({@code v7 -> v8}) surface
 * exact per-SKU deltas ({@code +2 C}) without mutating the source configuration.
 */
@Service
public class FrozenBundleReconfigurationService {

    public static final String ERR_SNAPSHOT_RELEASE_MISMATCH = "FROZEN_BUNDLE_RELEASE_MISMATCH";

    public PinnedBundleConfiguration pinConfiguration(
            String sessionKey,
            FrozenBundleStructure frozen,
            String ruleSetVersion,
            Map<String, String> selections) {
        if (frozen == null || frozen.releaseVersion() == null || frozen.releaseVersion().isBlank()) {
            throw new BusinessException("Frozen bundle structure with releaseVersion is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        Map<String, String> safeSelections = selections == null ? Map.of() : Map.copyOf(selections);
        String hash = ConfigurationHasher.compute(safeSelections, frozen.releaseVersion(), ruleSetVersion);
        return new PinnedBundleConfiguration(
                sessionKey,
                frozen.releaseVersion(),
                ruleSetVersion,
                safeSelections,
                effectiveQuantities(frozen),
                hash,
                frozen.structureDigest());
    }

    /**
     * Reopens and converts an existing configuration strictly against its pinned frozen release structure,
     * preserving selections, {@code configurationHash}, and exact quantities even after newer releases activate.
     */
    public PinnedBundleConfiguration reopenAndConvert(
            PinnedBundleConfiguration existing,
            FrozenBundleStructure pinnedReleaseStructure) {
        if (existing == null || pinnedReleaseStructure == null) {
            throw new BusinessException("Existing configuration and pinned frozen bundle structure are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (!Objects.equals(existing.catalogVersion(), pinnedReleaseStructure.releaseVersion())
                || !Objects.equals(existing.structureDigest(), pinnedReleaseStructure.structureDigest())) {
            throw new BusinessException(
                    "Pinned configuration release " + existing.catalogVersion()
                            + " does not match supplied frozen bundle structure "
                            + pinnedReleaseStructure.releaseVersion(),
                    HttpStatus.CONFLICT, ERR_SNAPSHOT_RELEASE_MISMATCH);
        }
        String recomputedHash = ConfigurationHasher.compute(
                existing.selections(), existing.catalogVersion(), existing.ruleSetVersion());
        if (!Objects.equals(recomputedHash, existing.configurationHash())) {
            throw new BusinessException("Pinned configuration hash integrity check failed",
                    HttpStatus.CONFLICT, "CONFIGURATION_HASH_MISMATCH");
        }
        return new PinnedBundleConfiguration(
                existing.sessionKey(),
                existing.catalogVersion(),
                existing.ruleSetVersion(),
                Map.copyOf(existing.selections()),
                effectiveQuantities(pinnedReleaseStructure),
                recomputedHash,
                existing.structureDigest());
    }

    /**
     * Non-mutating upgrade/reconfigure preview from {@code existing} (e.g., {@code v7}) to {@code target}
     * (e.g., {@code v8}), surfacing exact per-SKU quantity deltas (e.g., {@code +2 C}) while leaving the
     * source configuration untouched.
     */
    public BundleUpgradePreviewDto previewUpgrade(
            PinnedBundleConfiguration existing,
            FrozenBundleStructure target) {
        if (existing == null || target == null) {
            throw new BusinessException("Existing configuration and target frozen bundle structure are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        Map<String, Integer> before = existing.effectiveQuantities() == null
                ? Map.of() : existing.effectiveQuantities();
        Map<String, Integer> after = effectiveQuantities(target);

        Set<String> allSkus = new LinkedHashSet<>();
        allSkus.addAll(before.keySet());
        allSkus.addAll(after.keySet());

        List<BundleQuantityDelta> deltas = new ArrayList<>();
        for (String sku : allSkus) {
            int prev = before.getOrDefault(sku, 0);
            int next = after.getOrDefault(sku, 0);
            if (prev != next) {
                deltas.add(new BundleQuantityDelta(sku, prev, next, next - prev));
            }
        }

        String targetHash = ConfigurationHasher.compute(
                existing.selections(), target.releaseVersion(), existing.ruleSetVersion());

        return new BundleUpgradePreviewDto(
                existing.catalogVersion(),
                target.releaseVersion(),
                existing.configurationHash(),
                targetHash,
                false,
                List.copyOf(deltas));
    }

    private static Map<String, Integer> effectiveQuantities(FrozenBundleStructure frozen) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (frozen.flattenedLines() != null) {
            for (FrozenBundleLine line : frozen.flattenedLines()) {
                map.merge(line.sku(), line.effectiveQuantity(), Integer::sum);
            }
        }
        return Map.copyOf(map);
    }
}
