package com.opencrm.product.bundlesnapshot;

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
 * DRG-420 (A3.3): Explicit repair case recorded whenever a historical frozen bundle structure revision is absent,
 * preventing silent expansion from live mutable draft state while preserving accepted order evidence.
 */
@Entity
@Table(name = "bundle_structure_repair_cases")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BundleStructureRepairCase extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_version", nullable = false, length = 64)
    private String releaseVersion;

    @Column(name = "root_product_id", nullable = false)
    private Long rootProductId;

    @Column(name = "missing_component_sku", nullable = false, length = 100)
    private String missingComponentSku;

    @Column(name = "missing_revision", nullable = false, length = 64)
    private String missingRevision;

    @Column(name = "order_reference", length = 128)
    private String orderReference;

    @Column(name = "error_code", nullable = false, length = 64)
    @Builder.Default
    private String errorCode = "MISSING_HISTORICAL_STRUCTURE";

    @Column(name = "detail", nullable = false, columnDefinition = "TEXT")
    private String detail;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "OPEN";
}
