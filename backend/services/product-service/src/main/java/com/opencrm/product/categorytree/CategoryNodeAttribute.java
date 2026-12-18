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

/** DRG-419: AssignAttribute. An attribute definition assigned to a node applies to the node's whole subtree. */
@Entity
@Table(name = "category_node_attributes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class CategoryNodeAttribute extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 1902448003191435013L;

    @Column(name = "category_node_id", nullable = false, updatable = false)
    private Long categoryNodeId;

    @Column(name = "attribute_id", nullable = false, updatable = false)
    private Long attributeId;
}
