package com.opencrm.product.classification;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

/**
 * DRG-493 / BC-15-01 ClassificationRecord: the current export classification of one product. One row per
 * product (V1_13 unique index); reclassifying replaces the values in place.
 */
@Entity
@Table(name = "product_classifications")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ProductClassification extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 616457849187834423L;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    /** Copied from the product when the record is first written (same interim tid as products.tenant_id). */
    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "eccn", nullable = false, length = 32)
    private String eccn;

    @Column(name = "hs_code", nullable = false, length = 10)
    private String hsCode;

    @Column(name = "country_of_origin", nullable = false, length = 2)
    private String countryOfOrigin;

    @Column(name = "classified_at", nullable = false)
    private Instant classifiedAt;
}
