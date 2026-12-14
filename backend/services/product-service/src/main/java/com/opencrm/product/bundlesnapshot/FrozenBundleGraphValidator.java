package com.opencrm.product.bundlesnapshot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleNodeSpec;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleWritePath;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.ResolvedFrozenNode;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Atomic multi-level bundle graph validator shared across every write path ({@code CREATE}, {@code ADD_ITEM},
 * {@code IMPORT}, {@code COMPOSE}) enforcing:
 * <ul>
 *   <li>No cycles (reports exact offending path).</li>
 *   <li>Maximum 3 bundle levels (depth &gt; 3 rejected with exact offending path).</li>
 *   <li>Maximum 1,000 component nodes under root (node 1,001 rejected with exact offending path).</li>
 *   <li>Valid cardinality bounds ({@code minQuantity <= defaultQuantity <= maxQuantity}).</li>
 * </ul>
 */
public final class FrozenBundleGraphValidator {

    public static final int MAX_DEPTH = 3;
    public static final int MAX_COMPONENT_NODES = 1000;
    public static final String ERR_BUNDLE_CYCLE = "BUNDLE_CYCLE";
    public static final String ERR_BUNDLE_DEPTH_EXCEEDED = "BUNDLE_DEPTH_EXCEEDED";
    public static final String ERR_BUNDLE_TOO_LARGE = "BUNDLE_TOO_LARGE";
    public static final String ERR_INVALID_CARDINALITY = "BUNDLE_INVALID_CARDINALITY";

    private FrozenBundleGraphValidator() {
    }

    public record ValidatedGraph(
            ResolvedFrozenNode root,
            int maxDepth,
            int totalNodeCount,
            Map<String, Integer> effectiveQuantitiesBySku) {
    }

    public static ValidatedGraph validateAndResolve(BundleWritePath writePath, BundleNodeSpec root) {
        if (root == null || root.productId() == null || root.sku() == null || root.sku().isBlank()) {
            throw new BusinessException("Root bundle node with productId and sku is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        BundleWritePath effectivePath = writePath == null ? BundleWritePath.COMPOSE : writePath;
        WalkState state = new WalkState();
        Set<Long> activeIds = new LinkedHashSet<>();
        List<String> activePath = new ArrayList<>();
        ResolvedFrozenNode resolvedRoot = walk(root, 1, 1, effectivePath, activeIds, activePath, state);
        return new ValidatedGraph(
                resolvedRoot,
                state.maxDepth,
                state.componentNodeCount,
                Map.copyOf(state.effectiveQuantitiesBySku));
    }

    private static ResolvedFrozenNode walk(
            BundleNodeSpec node,
            int level,
            int parentMultiplier,
            BundleWritePath writePath,
            Set<Long> activeIds,
            List<String> activePath,
            WalkState state) {
        String label = node.sku() != null && !node.sku().isBlank()
                ? node.sku().trim() : String.valueOf(node.productId());
        List<String> currentPath = new ArrayList<>(activePath);
        currentPath.add(label);

        if (activeIds.contains(node.productId())) {
            throw new BundleGraphViolationException(
                    ERR_BUNDLE_CYCLE,
                    "Cycle detected on write path " + writePath + " along " + String.join(" -> ", currentPath),
                    writePath,
                    currentPath,
                    level,
                    state.componentNodeCount);
        }

        if (level > MAX_DEPTH) {
            throw new BundleGraphViolationException(
                    ERR_BUNDLE_DEPTH_EXCEEDED,
                    "Bundle depth " + level + " exceeds maximum " + MAX_DEPTH + " along "
                            + String.join(" -> ", currentPath),
                    writePath,
                    currentPath,
                    level,
                    state.componentNodeCount);
        }

        if (level > 1) {
            state.componentNodeCount++;
            if (state.componentNodeCount > MAX_COMPONENT_NODES) {
                throw new BundleGraphViolationException(
                        ERR_BUNDLE_TOO_LARGE,
                        "Bundle tree exceeds maximum " + MAX_COMPONENT_NODES + " component nodes at "
                                + String.join(" -> ", currentPath),
                        writePath,
                        currentPath,
                        level,
                        state.componentNodeCount);
            }
        }

        validateCardinality(node, currentPath);

        state.maxDepth = Math.max(state.maxDepth, level);
        int localQty = Math.max(node.quantity(), 1);
        int effectiveQty = Math.multiplyExact(parentMultiplier, localQty);
        if (level > 1) {
            state.effectiveQuantitiesBySku.merge(label, effectiveQty, Integer::sum);
        }

        activeIds.add(node.productId());
        activePath.add(label);
        List<ResolvedFrozenNode> resolvedChildren = new ArrayList<>();
        List<BundleNodeSpec> children = node.children() == null ? List.of() : node.children();
        for (BundleNodeSpec child : children) {
            resolvedChildren.add(walk(child, level + 1, effectiveQty, writePath, activeIds, activePath, state));
        }
        activePath.removeLast();
        activeIds.remove(node.productId());

        return new ResolvedFrozenNode(
                node.productId(),
                label,
                node.componentVersion(),
                level,
                localQty,
                effectiveQty,
                node.required(),
                node.minQuantity(),
                node.maxQuantity(),
                node.defaultQuantity(),
                List.copyOf(resolvedChildren));
    }

    private static void validateCardinality(BundleNodeSpec node, List<String> path) {
        int min = node.minQuantity();
        int max = node.maxQuantity();
        int def = node.defaultQuantity();
        if (min < 0 || (max > 0 && min > max) || (node.required() && min < 1)
                || def < min || (max > 0 && def > max)) {
            throw new BusinessException(
                    "Invalid cardinality bounds at " + String.join(" -> ", path),
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_INVALID_CARDINALITY);
        }
    }

    private static final class WalkState {
        int maxDepth = 0;
        int componentNodeCount = 0;
        final Map<String, Integer> effectiveQuantitiesBySku = new LinkedHashMap<>();
    }
}
