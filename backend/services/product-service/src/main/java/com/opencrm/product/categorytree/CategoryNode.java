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

/** DRG-419: one node of a tenant's CategoryTree. A null parent is a root; the parent never changes. */
@Entity
@Table(name = "product_category_nodes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class CategoryNode extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -5172306605811800411L;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "parent_id", updatable = false)
    private Long parentId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;
}
