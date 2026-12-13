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
 * DRG-1065 (N3.1..N3.2): Layer 2 — Sellable Variant with stable SKU, unique axis combination within its family,
 * and stable {@code fulfillmentIdentity} / {@code orderIdentifier}.
 */
@Entity
@Table(name = "product_sellable_variants")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductSellableVariant extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "family_id", nullable = false)
    private Long familyId;

    @Column(name = "sku", nullable = false, length = 100)
    private String sku;

    @Column(name = "fulfillment_identity", nullable = false, length = 128)
    private String fulfillmentIdentity;

    @Column(name = "order_identifier", nullable = false, length = 128)
    private String orderIdentifier;

    @Column(name = "axis_values_json", nullable = false, columnDefinition = "TEXT")
    private String axisValuesJson;

    @Column(name = "axis_signature", nullable = false, length = 128)
    private String axisSignature;
}
