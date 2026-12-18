package com.opencrm.product.bundle;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

@Entity
@Table(name = "product_bundle_items", indexes = {
    @Index(name = "idx_bundle_item_bundle_id", columnList = "bundle_id"),
    @Index(name = "idx_bundle_item_product_id", columnList = "product_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class BundleItem extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 8161365965744727898L;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bundle_id", nullable = false)
    private ProductBundle bundle;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "quantity", nullable = false)
    @Builder.Default
    private int quantity = 1;

    @Column(name = "is_optional", nullable = false)
    @Builder.Default
    private boolean optional = false;

    @Column(name = "sort_order")
    @Builder.Default
    private int sortOrder = 0;

    /** DRG-420: SKU and catalog version of a composed component. All four fields are null on unpinned items. */
    @Column(name = "component_sku", length = 100)
    private String componentSku;

    @Column(name = "catalog_version_id", length = 36)
    private String catalogVersionId;

    @Column(name = "min_quantity")
    private Integer minQuantity;

    @Column(name = "max_quantity")
    private Integer maxQuantity;

    public boolean isPinned() {
        return catalogVersionId != null;
    }

    /** Whether a quantity fits a component's cardinality. A required component needs at least one. */
    public static boolean fitsCardinality(boolean optional, int quantity, int minQuantity, int maxQuantity) {
        return (optional || minQuantity >= 1)
                && quantity >= 1 && quantity >= minQuantity && quantity <= maxQuantity;
    }
}
