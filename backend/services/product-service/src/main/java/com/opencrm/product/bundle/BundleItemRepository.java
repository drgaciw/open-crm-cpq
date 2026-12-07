package com.opencrm.product.bundle;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BundleItemRepository extends JpaRepository<BundleItem, Long> {

    Optional<BundleItem> findByIdAndDeletedFalse(Long id);

    List<BundleItem> findByBundleIdAndDeletedFalse(Long bundleId);

    /** Items that use a product as a component, across all bundles (DRG-420 nesting checks). */
    List<BundleItem> findByProductIdAndDeletedFalse(Long productId);
}
