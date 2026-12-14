package com.opencrm.product.categorytree;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * DRG-419: the CategoryTree node a product sits in, at most one per product. Unrelated to the flat
 * {@code products.category} enum.
 */
@Entity
@Table(name = "product_category_assignments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ProductCategoryAssignment extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -8379008174970619366L;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "category_node_id", nullable = false)
    private Long categoryNodeId;
}
