package com.opencrm.product.impact;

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
 * DRG-1063 (A8.3): Recorded discrepancy when an attachment/PDF excerpt claims pricing or readiness that
 * is absent from effective catalog/price-book records.
 */
@Entity
@Table(name = "release_readiness_discrepancies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReleaseReadinessDiscrepancy extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_id", nullable = false, length = 64)
    private String releaseId;

    @Column(name = "market_scope", nullable = false, length = 64)
    private String marketScope;

    @Column(name = "source_reference", nullable = false, length = 256)
    private String sourceReference;

    @Column(name = "product_owner", nullable = false, length = 128)
    private String productOwner;

    @Column(name = "discrepancy_code", nullable = false, length = 64)
    private String discrepancyCode;

    @Column(name = "detail", nullable = false, columnDefinition = "TEXT")
    private String detail;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "OPEN";
}
