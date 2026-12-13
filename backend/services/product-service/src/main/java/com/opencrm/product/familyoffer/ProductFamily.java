package com.opencrm.product.familyoffer;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * DRG-1065 (N3.1..N3.2): Layer 1 — Product Family defining shared specifications and declared variant axes.
 */
@Entity
@Table(name = "product_families")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductFamily extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "family_code", nullable = false, length = 100)
    private String familyCode;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "common_specs_json", nullable = false, columnDefinition = "TEXT")
    private String commonSpecsJson;

    @Column(name = "declared_axes_json", nullable = false, columnDefinition = "TEXT")
    private String declaredAxesJson;
}
