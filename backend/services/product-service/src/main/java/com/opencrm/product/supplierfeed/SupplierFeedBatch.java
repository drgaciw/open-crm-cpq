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

import java.time.Instant;

/**
 * DRG-1066 (N4.1..N4.2): Supplier feed batch record enforcing tenant+source+idempotencyKey uniqueness.
 */
@Entity
@Table(name = "supplier_feed_batches")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierFeedBatch extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "source", nullable = false, length = 128)
    private String source;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(name = "revision", nullable = false, length = 64)
    private String revision;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "draft_id", length = 64)
    private String draftId;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "valid_rows", nullable = false)
    private int validRows;

    @Column(name = "error_rows", nullable = false)
    private int errorRows;

    @Column(name = "applied_change_count", nullable = false)
    @Builder.Default
    private int appliedChangeCount = 0;

    @Column(name = "summary_json", nullable = false, columnDefinition = "TEXT")
    private String summaryJson;

    @Column(name = "applied_by", length = 128)
    private String appliedBy;

    @Column(name = "applied_at")
    private Instant appliedAt;
}
