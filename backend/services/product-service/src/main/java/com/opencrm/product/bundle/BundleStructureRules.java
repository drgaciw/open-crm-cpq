package com.opencrm.product.bundle;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.CatalogPublishLock;
import com.opencrm.product.catalog.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The structure rules every bundle write obeys (DRG-420, DRG-968): one live bundle per product, at most
 * {@link #MAX_LEVELS} levels, no cycles, and at most {@link #MAX_NODES} component nodes in any tree. Create,
 * add-item and compose all call {@link #verify}, under one tenant-wide lock.
 *
 * <p>The check evaluates the tree as it would be after the write, for the bundle itself and for every bundle above
 * it, so a write that would leave an existing parent unresolvable is refused. Each product is walked once per check.
 */
@Component
@RequiredArgsConstructor
class BundleStructureRules {

    /** Most bundle levels in one tree, counting the top bundle as level 1. */
    static final int MAX_LEVELS = 3;

    /** Most component nodes (every component at every level) in one resolved tree. */
    static final int MAX_NODES = 1000;

    /** Most live components a single bundle may hold; the same limit ComposeBundleRequest has. */
    static final int MAX_COMPONENTS = 100;

    private final ProductBundleRepository bundleRepository;
    private final BundleItemRepository bundleItemRepository;
    private final ProductRepository productRepository;
    private final CatalogPublishLock advisoryLock;
    private final JdbcTemplate jdbc;

    /** How long a bundle write waits for the tenant-wide structure lock before it answers 503. */
    @Value("${opencrm.product.bundle.lock-timeout-ms:5000}")
    private long lockTimeoutMs = 5000;

    private record Shape(int levels, long nodes) {
    }

    /** Serializes same-tenant bundle writes so two of them cannot jointly create a cycle or break a limit. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lock(String tenantId) {
        // A waiter that cannot get the lock in time gives up, so waiters cannot hold every pooled connection.
        jdbc.query("SELECT set_config('lock_timeout', ?, true)", _ -> null, lockTimeoutMs + "ms");
        try {
            advisoryLock.lock("bundle-compose:" + Objects.toString(tenantId, ""));
        } catch (DataAccessException e) {
            throw new BusinessException("Another change to this tenant's bundles is in progress; retry shortly",
                    HttpStatus.SERVICE_UNAVAILABLE, "BUNDLE_WRITE_BUSY");
        } finally {
            // Best effort: after a timeout the transaction is aborted and this is skipped by the rollback.
            try {
                jdbc.query("SELECT set_config('lock_timeout', '0', true)", _ -> null);
            } catch (DataAccessException ignored) {
                // the transaction is already aborted
            }
        }
    }

    /**
     * Refuses the write unless the tree stays valid.
     *
     * @param bundleId          the bundle being written, or null for a bundle that does not exist yet
     * @param rootProductId     the bundle's product
     * @param componentProductIds the bundle's components after the write
     * @return true when other bundles contain the bundle's product (the bundle is nested)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean verify(Long bundleId, Long rootProductId, List<Long> componentProductIds, String tenantId) {
        lock(tenantId);
        boolean duplicate = bundleRepository.findByProductIdAndDeletedFalse(rootProductId).stream()
                .anyMatch(other -> !Objects.equals(other.getId(), bundleId));
        if (duplicate) {
            throw new BusinessException("Product " + rootProductId + " already has a bundle; "
                    + "a product can have one live bundle", HttpStatus.CONFLICT,
                    "BUNDLE_PRODUCT_ALREADY_HAS_BUNDLE");
        }

        Set<Long> tops = new HashSet<>();
        boolean nested = collectTops(rootProductId, new HashSet<>(Set.of(rootProductId)), tops, tenantId);
        if (tops.isEmpty()) {
            tops.add(rootProductId);
        }
        Map<Long, Shape> memo = new HashMap<>();
        for (Long top : tops) {
            shape(top, rootProductId, componentProductIds, new HashSet<>(), memo);
        }
        return nested;
    }

    /** Collects the bundles above a product that are not themselves in a bundle; true if the product has any parent. */
    private boolean collectTops(Long productId, Set<Long> seen, Set<Long> tops, String tenantId) {
        boolean hasParent = false;
        for (BundleItem item : bundleItemRepository.findByProductIdAndDeletedFalse(productId)) {
            ProductBundle parent = item.getBundle();
            Long parentProductId = parent.getProductId();
            if (parent.isDeleted() || !ownedBy(parentProductId, tenantId)) {
                continue;
            }
            hasParent = true;
            if (seen.add(parentProductId)) {
                collectTops(parentProductId, seen, tops, tenantId);
            }
        }
        if (!hasParent) {
            tops.add(productId);
        }
        return hasParent;
    }

    private boolean ownedBy(Long productId, String tenantId) {
        return productRepository.findByIdAndDeletedFalse(productId)
                .filter(product -> Objects.equals(product.getTenantId(), tenantId))
                .isPresent();
    }

    /** Levels and component nodes under a product's bundle: zero for a product that is not a bundle. */
    private Shape shape(Long productId, Long rootProductId, List<Long> rootComponents, Set<Long> path,
                        Map<Long, Shape> memo) {
        if (path.contains(productId)) {
            throw new BusinessException("Product " + productId + " would contain itself", "BUNDLE_CYCLE");
        }
        Shape known = memo.get(productId);
        if (known != null) {
            if (path.size() + known.levels() > MAX_LEVELS) {
                throw new BusinessException("Bundles can be nested at most " + MAX_LEVELS + " levels",
                        "BUNDLE_DEPTH_EXCEEDED");
            }
            return known;
        }
        List<Long> components;
        if (Objects.equals(productId, rootProductId)) {
            components = rootComponents;
        } else {
            Optional<ProductBundle> bundle = childBundle(productId);
            if (bundle.isEmpty()) {
                return new Shape(0, 0);
            }
            components = bundle.get().getItems().stream()
                    .filter(item -> !item.isDeleted()).map(bundleItem -> bundleItem.getProductId()).toList();
        }
        path.add(productId);
        if (path.size() > MAX_LEVELS) {
            throw new BusinessException("Bundles can be nested at most " + MAX_LEVELS + " levels",
                    "BUNDLE_DEPTH_EXCEEDED");
        }
        int below = 0;
        long nodes = 0;
        for (Long component : components) {
            Shape child = shape(component, rootProductId, rootComponents, path, memo);
            below = Math.max(below, child.levels());
            nodes += 1 + child.nodes();
            if (nodes > MAX_NODES) {
                throw tooLarge();
            }
        }
        path.remove(productId);
        Shape result = new Shape(1 + below, nodes);
        memo.put(productId, result);
        return result;
    }

    /** The bundle that defines a product's structure, if it is a bundle. More than one cannot be expanded. */
    Optional<ProductBundle> childBundle(Long productId) {
        List<ProductBundle> bundles = bundleRepository.findByProductIdAndDeletedFalse(productId);
        if (bundles.size() > 1) {
            throw new BusinessException("Product " + productId + " has more than one bundle; cannot expand it",
                    "BUNDLE_COMPONENT_AMBIGUOUS");
        }
        return bundles.stream().findFirst();
    }

    static BusinessException tooLarge() {
        return new BusinessException("A bundle tree can contain at most " + MAX_NODES + " components in total",
                "BUNDLE_TOO_LARGE");
    }
}
