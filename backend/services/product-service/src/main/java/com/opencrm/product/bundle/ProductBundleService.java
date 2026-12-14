package com.opencrm.product.bundle;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ProductCatalogLifecycleEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Routes are scoped to the caller's tenant through the bundle's parent product; anything else reads as not found. */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProductBundleService {

    private final ProductBundleRepository bundleRepository;
    private final BundleItemRepository bundleItemRepository;
    private final ProductRepository productRepository;
    private final ProductBundleMapper bundleMapper;
    private final OutboxEventPublisher outboxEventPublisher;
    private final BundleStructureRules rules;

    public ProductBundleDto create(ProductBundleCreateRequest request) {
        log.debug("Creating bundle for product ID: {}", request.getProductId());

        String tenantId = ProductTenantResolver.currentTenantId();
        rules.lock(tenantId);
        requireOwnedProduct(request.getProductId());
        rules.verify(null, request.getProductId(), List.of(), tenantId);

        ProductBundle bundle = bundleMapper.toEntity(request);
        ProductBundle saved = bundleRepository.save(bundle);
        log.info("Created bundle with ID: {}", saved.getId());

        return bundleMapper.toDto(saved);
    }

    @Transactional(readOnly = true)
    public ProductBundleDto getById(Long id) {
        return bundleMapper.toDto(requireOwnedBundle(id));
    }

    @Transactional(readOnly = true)
    public List<ProductBundleDto> getByProductId(Long productId) {
        requireOwnedProduct(productId);
        return bundleRepository.findByProductIdAndDeletedFalse(productId)
                .stream().map(bundleMapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public Page<ProductBundleDto> list(Pageable pageable) {
        return bundleRepository.findByTenantIdAndDeletedFalse(ProductTenantResolver.currentTenantId(), pageable)
                .map(bundleMapper::toDto);
    }

    public ProductBundleDto update(Long id, ProductBundleUpdateRequest request) {
        ProductBundle bundle = requireOwnedBundle(id);

        Integer minItems = request.minItems();
        Integer maxItems = request.maxItems();
        if (minItems != null && maxItems != null && minItems > maxItems) {
            throw new BusinessException("Minimum items cannot exceed maximum items", "BUNDLE_INVALID_ITEM_LIMITS");
        }
        if (maxItems != null && bundle.getItems().size() > maxItems) {
            throw new BusinessException("Maximum items cannot be fewer than the current number of items",
                    "BUNDLE_MAX_ITEMS_EXCEEDED");
        }
        if (request.discountType() == DiscountType.PERCENTAGE && request.discountValue() != null
                && request.discountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new BusinessException("Percentage discount cannot exceed 100", "BUNDLE_INVALID_DISCOUNT");
        }

        bundle.setName(request.name().trim());
        bundle.setDescription(request.description());
        bundle.setDiscountType(request.discountType() == null ? DiscountType.NONE : request.discountType());
        bundle.setDiscountValue(request.discountValue());
        bundle.setMinItems(minItems);
        bundle.setMaxItems(maxItems);
        ProductBundle saved = bundleRepository.save(bundle);
        publishBundleStructureChanged(saved, "BUNDLE_UPDATED");
        return bundleMapper.toDto(saved);
    }

    public ProductBundleDto updateItem(Long bundleId, Long itemId, BundleItemUpdateRequest request) {
        ProductBundle bundle = requireOwnedBundle(bundleId);
        BundleItem item = requireItemOf(bundleId, itemId);

        if (item.isPinned() && !BundleItem.fitsCardinality(request.optional(), request.quantity(),
                item.getMinQuantity(), item.getMaxQuantity())) {
            throw new BusinessException("Quantity or optionality is outside the composed component cardinality",
                    "BUNDLE_INVALID_CARDINALITY");
        }

        item.setQuantity(request.quantity());
        item.setOptional(request.optional());
        item.setSortOrder(request.sortOrder());
        bundleItemRepository.save(item);
        publishBundleStructureChanged(bundle, "ITEM_UPDATED");
        return bundleMapper.toDto(bundle);
    }

    public void delete(Long id) {
        ProductBundle bundle = requireOwnedBundle(id);
        bundle.softDelete();
        bundleRepository.save(bundle);
        log.info("Deleted bundle ID: {}", id);
    }

    public ProductBundleDto addItem(Long bundleId, BundleItemCreateRequest request) {
        log.debug("Adding item to bundle ID: {}", bundleId);

        String tenantId = ProductTenantResolver.currentTenantId();
        rules.lock(tenantId);
        ProductBundle bundle = requireOwnedBundle(bundleId);
        requireOwnedProduct(request.getProductId());

        if (bundle.getMaxItems() != null && bundle.getItems().size() >= bundle.getMaxItems()) {
            throw new BusinessException(
                    "Bundle has reached maximum items (" + bundle.getMaxItems() + ")",
                    "BUNDLE_MAX_ITEMS_EXCEEDED"
            );
        }
        List<Long> components = new ArrayList<>(bundle.getItems().stream()
                .filter(existing -> !existing.isDeleted()).map(bundleItem -> bundleItem.getProductId()).toList());
        if (components.size() >= BundleStructureRules.MAX_COMPONENTS) {
            throw new BusinessException("Bundle has reached the limit of "
                    + BundleStructureRules.MAX_COMPONENTS + " components", "BUNDLE_MAX_ITEMS_EXCEEDED");
        }
        components.add(request.getProductId());
        if (rules.verify(bundle.getId(), bundle.getProductId(), components, tenantId)) {
            // A nested bundle's items must be pinned to a SKU and catalog version, or its parents stop resolving.
            throw new BusinessException("Bundle " + bundleId + " is part of another bundle; change its components "
                    + "with the compose route so they are pinned to a SKU and catalog version",
                    HttpStatus.CONFLICT, "BUNDLE_ITEM_REQUIRES_COMPOSE");
        }

        BundleItem item = BundleItem.builder()
                .bundle(bundle)
                .productId(request.getProductId())
                .quantity(request.getQuantity())
                .optional(request.isOptional())
                .sortOrder(request.getSortOrder())
                .build();

        bundle.getItems().add(item);
        ProductBundle saved = bundleRepository.save(bundle);
        publishBundleStructureChanged(saved, "ITEM_ADDED");
        log.info("Added item to bundle ID: {}", bundleId);

        return bundleMapper.toDto(saved);
    }

    public void removeItem(Long bundleId, Long itemId) {
        ProductBundle bundle = requireOwnedBundle(bundleId);
        BundleItem item = requireItemOf(bundleId, itemId);

        if (bundle.getMinItems() != null && bundle.getItems().size() <= bundle.getMinItems()) {
            throw new BusinessException(
                    "Bundle requires minimum " + bundle.getMinItems() + " items",
                    "BUNDLE_MIN_ITEMS_REQUIRED"
            );
        }

        item.softDelete();
        bundleItemRepository.save(item);
        publishBundleStructureChanged(bundle, "ITEM_REMOVED");
        log.info("Removed item {} from bundle {}", itemId, bundleId);
    }

    /** Same tenant rule as {@link BundleStructureService}: a null tenant matches only a null tenant. */
    private ProductBundle requireOwnedBundle(Long bundleId) {
        String tenantId = ProductTenantResolver.currentTenantId();
        return bundleRepository.findByIdAndDeletedFalse(bundleId)
                .filter(bundle -> productRepository.findByIdAndDeletedFalse(bundle.getProductId())
                        .filter(product -> Objects.equals(product.getTenantId(), tenantId))
                        .isPresent())
                .orElseThrow(() -> new ResourceNotFoundException("ProductBundle", bundleId));
    }

    private void requireOwnedProduct(Long productId) {
        String tenantId = ProductTenantResolver.currentTenantId();
        productRepository.findByIdAndDeletedFalse(productId)
                .filter(product -> Objects.equals(product.getTenantId(), tenantId))
                .orElseThrow(() -> new ResourceNotFoundException("Product", productId));
    }

    private BundleItem requireItemOf(Long bundleId, Long itemId) {
        return bundleItemRepository.findByIdAndDeletedFalse(itemId)
                .filter(item -> bundleId.equals(item.getBundle().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("BundleItem", itemId));
    }

    /** The single emitter of BundleStructureChanged (ADR-018 D5); BundleStructureService calls it after a compose. */
    public void publishBundleStructureChanged(ProductBundle bundle, String changeType) {
        outboxEventPublisher.publish(
                "ProductBundle",
                bundle.getId().toString(),
                EventContractRegistry.BUNDLE_STRUCTURE_CHANGED_V1,
                new ProductCatalogLifecycleEvent(
                        String.valueOf(bundle.getProductId()),
                        changeType,
                        Instant.now()
                )
        );
    }
}
