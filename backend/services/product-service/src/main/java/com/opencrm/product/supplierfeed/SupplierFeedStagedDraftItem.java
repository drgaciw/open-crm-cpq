package com.opencrm.product.supplierfeed;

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
 * DRG-1066 (N4.1..N4.2): Staged draft item persisted atomically as part of a supplier feed draft apply.
 */
@Entity
@Table(name = "supplier_feed_staged_draft_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierFeedStagedDraftItem extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "batch_id", nullable = false)
    private Long batchId;

    @Column(name = "draft_id", nullable = false, length = 64)
    private String draftId;

    @Column(name = "row_number", nullable = false)
    private int rowNumber;

    @Column(name = "sku", nullable = false, length = 100)
    private String sku;

    @Column(name = "operation", nullable = false, length = 32)
    private String operation;

    @Column(name = "normalized_unit", nullable = false, length = 32)
    private String normalizedUnit;

    @Column(name = "base_revision", length = 64)
    private String baseRevision;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "source_lineage", nullable = false, length = 256)
    private String sourceLineage;
}
