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

import java.time.Instant;

/**
 * DRG-1063 (N1.1..N1.2): Persisted audit trail of product change-impact previews.
 */
@Entity
@Table(name = "product_change_impact_previews")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductChangeImpactPreview extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "target_sku", nullable = false, length = 100)
    private String targetSku;

    @Column(name = "active_release", nullable = false, length = 64)
    private String activeRelease;

    @Column(name = "candidate_release", nullable = false, length = 64)
    private String candidateRelease;

    @Column(name = "change_kind", nullable = false, length = 64)
    private String changeKind;

    @Column(name = "coverage_complete", nullable = false)
    private boolean coverageComplete;

    @Column(name = "retirement_blocked", nullable = false)
    private boolean retirementBlocked;

    @Column(name = "preview_json", nullable = false, columnDefinition = "TEXT")
    private String previewJson;

    @Column(name = "preview_digest", nullable = false, length = 128)
    private String previewDigest;

    @Column(name = "evaluated_by", nullable = false, length = 128)
    private String evaluatedBy;

    @Column(name = "evaluated_at", nullable = false)
    private Instant evaluatedAt;
}
