package com.opencrm.product.bundle;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.BundleComposedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.CatalogVersion;
import com.opencrm.product.catalog.CatalogVersionProduct;
import com.opencrm.product.catalog.CatalogVersionProductRepository;
import com.opencrm.product.catalog.CatalogVersionRepository;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ComposeBundle and ResolveBundle (DRG-420 / BC-01-03).
 *
 * <p>Both are scoped to the caller's tenant through the bundle's parent product; another tenant's bundle reads as not
 * found. Components are referenced by SKU and published catalog version of the same tenant. A catalog version freezes
 * product fields, not bundle structure, so nesting always expands the child bundle's current structure.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class BundleStructureService {

    /** Most bundle levels in one tree, counting the requested bundle as level 1. */
    static final int MAX_LEVELS = BundleStructureRules.MAX_LEVELS;

    private final ProductBundleRepository bundleRepository;
    private final BundleItemRepository bundleItemRepository;
    private final ProductRepository productRepository;
    private final CatalogVersionRepository catalogVersionRepository;
    private final CatalogVersionProductRepository catalogVersionProductRepository;
    private final BundleStructureRules rules;
    private final PlatformTransactionManager transactionManager;
    private final OutboxEventPublisher outboxEventPublisher;
    private final ProductBundleService bundleService;

    private record Pinned(ComposeBundleRequest.Component request, CatalogVersionProduct snapshot,
                          int quantity, int sortOrder) {
    }

    /**
     * Replaces the bundle's structure and emits BundleComposed. The write holds the tenant-wide structure lock only
     * until it commits; the response is expanded afterwards in a separate read-only transaction.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ResolvedBundleDto compose(Long bundleId, ComposeBundleRequest request) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> write(bundleId, request));
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        return readOnly.execute(status -> resolve(bundleId));
    }

    private void write(Long bundleId, ComposeBundleRequest request) {
        String tenantId = ProductTenantResolver.currentTenantId();
        // Serializes same-tenant bundle writes so two of them cannot jointly create a cycle or break a limit.
        rules.lock(tenantId);
        ProductBundle bundle = requireBundle(bundleId, tenantId);

        checkItemLimits(request);
        List<Pinned> components = pin(request, tenantId);
        rules.verify(bundle.getId(), bundle.getProductId(),
                components.stream().map(component -> component.snapshot().getProductId()).toList(), tenantId);

        bundle.getItems().forEach(BundleItem::softDelete);
        List<BundleItem> added = components.stream().map(component -> toItem(bundle, component)).toList();
        bundleItemRepository.saveAll(added);
        bundle.getItems().addAll(added);
        bundle.setMinItems(request.minItems());
        bundle.setMaxItems(request.maxItems());
        ProductBundle saved = bundleRepository.save(bundle);

        publishComposed(saved, tenantId, added);
        log.info("Composed bundle {} with {} components", saved.getId(), added.size());
    }

    /** Expands the bundle to its component tree. */
    @Transactional(readOnly = true)
    public ResolvedBundleDto resolve(Long bundleId) {
        String tenantId = ProductTenantResolver.currentTenantId();
        ProductBundle bundle = requireBundle(bundleId, tenantId);
        return expand(bundle, requireProduct(bundle.getProductId()), 1, new HashSet<>(), tenantId, new Expansion());
    }

    private ProductBundle requireBundle(Long bundleId, String tenantId) {
        return bundleRepository.findByIdAndDeletedFalse(bundleId)
                .filter(bundle -> ownedBy(bundle.getProductId(), tenantId))
                .orElseThrow(() -> new ResourceNotFoundException("ProductBundle", bundleId));
    }

    private boolean ownedBy(Long productId, String tenantId) {
        return productRepository.findByIdAndDeletedFalse(productId)
                .filter(product -> Objects.equals(product.getTenantId(), tenantId))
                .isPresent();
    }

    private Product requireProduct(Long productId) {
        return productRepository.findByIdAndDeletedFalse(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", productId));
    }

    private static void checkItemLimits(ComposeBundleRequest request) {
        Integer min = request.minItems();
        Integer max = request.maxItems();
        int declared = request.components().size();
        if ((min != null && max != null && min > max)
                || (max != null && declared > max)
                || (min != null && declared < min)) {
            throw new BusinessException("Component count does not satisfy the bundle's min/max items",
                    "BUNDLE_INVALID_ITEM_LIMITS");
        }
    }

    private List<Pinned> pin(ComposeBundleRequest request, String tenantId) {
        List<Pinned> pinned = new ArrayList<>();
        Set<Long> productIds = new HashSet<>();
        for (ComposeBundleRequest.Component component : request.components()) {
            int quantity = component.quantity() != null ? component.quantity() : Math.max(component.minQuantity(), 1);
            if (!BundleItem.fitsCardinality(!component.required(), quantity,
                    component.minQuantity(), component.maxQuantity())) {
                throw new BusinessException("Invalid cardinality for component " + component.sku()
                        + ": a required component needs minQuantity >= 1, and the default quantity must lie within "
                        + "minQuantity..maxQuantity", "BUNDLE_INVALID_CARDINALITY");
            }
            CatalogVersionProduct snapshot = findSnapshot(component.catalogVersionId(), component.sku(), tenantId)
                    .map(Snapshot::product)
                    .orElseThrow(() -> new BusinessException("SKU " + component.sku()
                            + " is not published in catalog version " + component.catalogVersionId(),
                            "BUNDLE_COMPONENT_NOT_PUBLISHED"));
            if (!productIds.add(snapshot.getProductId())) {
                throw new BusinessException("Component " + component.sku() + " is listed more than once",
                        "BUNDLE_DUPLICATE_COMPONENT");
            }
            int sortOrder = component.sortOrder() != null ? component.sortOrder() : pinned.size();
            pinned.add(new Pinned(component, snapshot, quantity, sortOrder));
        }
        return pinned;
    }

    private record Snapshot(CatalogVersion version, CatalogVersionProduct product) {
    }

    private Optional<Snapshot> findSnapshot(String catalogVersionId, String sku, String tenantId) {
        return catalogVersionRepository.findByUuidAndTenantIdAndDeletedFalse(catalogVersionId, tenantId)
                .flatMap(version -> catalogVersionProductRepository
                        .findByCatalogVersionIdAndSku(version.getId(), sku)
                        .map(product -> new Snapshot(version, product)));
    }

    /** Per-resolve state: expanded subtrees are reused, and the total node count is bounded. */
    private static final class Expansion {
        private record Done(ResolvedBundleDto dto, long nodes) {
        }

        private final Map<String, Done> expanded = new HashMap<>();
        private long nodes;

        private void count(long added) {
            nodes += added;
            if (nodes > BundleStructureRules.MAX_NODES) {
                throw BundleStructureRules.tooLarge();
            }
        }
    }

    private ResolvedBundleDto expand(ProductBundle bundle, Product product, int level, Set<Long> path,
                                     String tenantId, Expansion expansion) {
        if (level > MAX_LEVELS) {
            throw depthExceeded();
        }
        String key = bundle.getId() + "@" + level;
        Expansion.Done done = expansion.expanded.get(key);
        if (done != null) {
            expansion.count(done.nodes());
            return done.dto();
        }
        long before = expansion.nodes;
        path.add(bundle.getProductId());
        List<ResolvedBundleDto.Component> components = bundle.getItems().stream()
                .filter(item -> !item.isDeleted())
                .sorted(Comparator.comparingInt(BundleItem::getSortOrder))
                .map(item -> expandItem(item, level, path, tenantId, expansion))
                .toList();
        path.remove(bundle.getProductId());
        ResolvedBundleDto dto = new ResolvedBundleDto(bundle.getId(), bundle.getProductId(), product.getSku(),
                bundle.getName(), level, bundle.getMinItems(), bundle.getMaxItems(), components);
        expansion.expanded.put(key, new Expansion.Done(dto, expansion.nodes - before));
        return dto;
    }

    private ResolvedBundleDto.Component expandItem(BundleItem item, int level, Set<Long> path, String tenantId,
                                                   Expansion expansion) {
        if (!item.isPinned()) {
            throw new BusinessException("Bundle item " + item.getId()
                    + " has no SKU and catalog version; compose the bundle first",
                    HttpStatus.CONFLICT, "BUNDLE_COMPONENT_UNPINNED");
        }
        expansion.count(1);
        Snapshot snapshot = findSnapshot(item.getCatalogVersionId(), item.getComponentSku(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "SKU " + item.getComponentSku() + " in catalog version " + item.getCatalogVersionId()));
        Long productId = snapshot.product().getProductId();
        if (path.contains(productId)) {
            throw cycle(productId);
        }
        ResolvedBundleDto nested = rules.childBundle(productId)
                .map(child -> expand(child, requireProduct(productId), level + 1, path, tenantId, expansion))
                .orElse(null);
        return new ResolvedBundleDto.Component(productId, snapshot.product().getSku(), snapshot.product().getName(),
                item.getCatalogVersionId(), snapshot.version().getVersionNumber(), !item.isOptional(),
                item.getQuantity(), item.getMinQuantity(), item.getMaxQuantity(), item.getSortOrder(), nested);
    }

    private static BundleItem toItem(ProductBundle bundle, Pinned component) {
        return BundleItem.builder()
                .bundle(bundle)
                .productId(component.snapshot().getProductId())
                .componentSku(component.snapshot().getSku())
                .catalogVersionId(component.request().catalogVersionId())
                .optional(!component.request().required())
                .minQuantity(component.request().minQuantity())
                .maxQuantity(component.request().maxQuantity())
                .quantity(component.quantity())
                .sortOrder(component.sortOrder())
                .build();
    }

    private void publishComposed(ProductBundle bundle, String tenantId, List<BundleItem> items) {
        Instant composedAt = Instant.now();
        outboxEventPublisher.publish(
                "ProductBundle",
                bundle.getId().toString(),
                EventContractRegistry.BUNDLE_COMPOSED_V1,
                new BundleComposedEvent(
                        bundle.getUuid(),
                        String.valueOf(bundle.getProductId()),
                        tenantId,
                        bundle.getMinItems(),
                        bundle.getMaxItems(),
                        items.stream()
                                .map(item -> new BundleComposedEvent.Component(
                                        item.getComponentSku(),
                                        item.getCatalogVersionId(),
                                        !item.isOptional(),
                                        item.getQuantity(),
                                        item.getMinQuantity(),
                                        item.getMaxQuantity()))
                                .toList(),
                        composedAt));
        // Existing consumers invalidate on BundleStructureChanged; composing changes the structure.
        bundleService.publishBundleStructureChanged(bundle, "BUNDLE_COMPOSED");
    }

    private static BusinessException cycle(Long productId) {
        return new BusinessException("Product " + productId + " would contain itself", "BUNDLE_CYCLE");
    }

    private static BusinessException depthExceeded() {
        return new BusinessException("Bundles can be nested at most " + MAX_LEVELS + " levels",
                "BUNDLE_DEPTH_EXCEEDED");
    }
}
