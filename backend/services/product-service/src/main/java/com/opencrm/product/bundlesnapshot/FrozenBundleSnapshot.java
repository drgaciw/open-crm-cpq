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

import java.time.Instant;

/**
 * DRG-420 (A3.1): Immutable frozen multi-level bundle snapshot per {@code (tenant_id, release_version, root_product_id)}.
 * Protected by PostgreSQL {@code 42501} trigger {@code trg_frozen_bundle_snapshots_immutable} once {@code FROZEN}.
 */
@Entity
@Table(name = "frozen_bundle_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FrozenBundleSnapshot extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_version", nullable = false, length = 64)
    private String releaseVersion;

    @Column(name = "root_bundle_id", nullable = false)
    private Long rootBundleId;

    @Column(name = "root_product_id", nullable = false)
    private Long rootProductId;

    @Column(name = "root_sku", nullable = false, length = 100)
    private String rootSku;

    @Column(name = "max_depth", nullable = false)
    private int maxDepth;

    @Column(name = "total_node_count", nullable = false)
    private int totalNodeCount;

    @Column(name = "structure_json", nullable = false, columnDefinition = "TEXT")
    private String structureJson;

    @Column(name = "structure_digest", nullable = false, length = 128)
    private String structureDigest;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "FROZEN";

    @Column(name = "frozen_by", nullable = false, length = 128)
    private String frozenBy;

    @Column(name = "frozen_at", nullable = false)
    private Instant frozenAt;
}
