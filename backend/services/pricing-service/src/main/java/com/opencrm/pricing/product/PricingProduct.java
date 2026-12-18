package com.opencrm.pricing.product;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * PricingProduct entity - lightweight product reference for pricing.
 */
@Entity
@Table(name = "pricing_products", indexes = {
    @Index(name = "idx_pricing_product_external_id", columnList = "external_id"),
    @Index(name = "idx_pricing_product_type", columnList = "product_type")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class PricingProduct extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 1746734838590036833L;

    @Column(name = "external_id", nullable = false, unique = true)
    private String externalId;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false)
    private ProductType productType;

    @Enumerated(EnumType.STRING)
    @Column(name = "category")
    private ProductCategory category;

    @Column(name = "list_price", precision = 19, scale = 4)
    private BigDecimal listPrice;

    @Column(name = "currency")
    @Builder.Default
    private String currency = "USD";

    @Column(name = "metadata", columnDefinition = "TEXT")
    private String metadata;

    /**
     * DRG-530: the catalog's unit of measure, replicated from ProductDefined / ProductRevised v1 by
     * {@link CatalogUnitReplicationConsumer}. {@code null} until an event for this product is applied.
     */
    @Column(name = "unit_of_measure", length = 50)
    private String unitOfMeasure;

    /** DRG-530: definedAt / revisedAt of the event {@link #unitOfMeasure} came from; older events are ignored. */
    @Column(name = "unit_of_measure_as_of")
    private Instant unitOfMeasureAsOf;
}
