package com.opencrm.product.relationship;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-576 + DRG-599 single-home effective-dated catalog product relationship with immutable versions
 * and sales-dispute state.
 */
@Entity
@Table(name = "product_relationships")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ProductRelationship extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -2144449880947324922L;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "source_sku", nullable = false, length = 128, updatable = false)
    private String sourceSku;

    @Column(name = "target_sku", nullable = false, length = 128, updatable = false)
    private String targetSku;

    @Enumerated(EnumType.STRING)
    @Column(name = "relationship_type", nullable = false, length = 32, updatable = false)
    private ProductRelationshipType relationshipType;

    @Column(name = "relationship_version", nullable = false, updatable = false)
    private Integer relationshipVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_status", nullable = false, length = 16)
    @Builder.Default
    private RelationshipLifecycleStatus lifecycleStatus = RelationshipLifecycleStatus.DRAFT;

    @Enumerated(EnumType.STRING)
    @Column(name = "dispute_status", nullable = false, length = 16)
    @Builder.Default
    private RelationshipDisputeStatus disputeStatus = RelationshipDisputeStatus.ACTIVE;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to", updatable = false)
    private LocalDate effectiveTo;

    @Column(name = "catalog_version", length = 64, updatable = false)
    private String catalogVersion;

    @Column(name = "quantity_mapping", columnDefinition = "text", updatable = false)
    private String quantityMapping;

    @Column(name = "dispute_reason", columnDefinition = "text")
    private String disputeReason;

    @Column(name = "resolution_note", columnDefinition = "text")
    private String resolutionNote;

    @PrePersist
    @Override
    protected void onCreate() {
        super.onCreate();
        if (getCreatedAt() == null) {
            setCreatedAt(Instant.now());
        }
        if (this.lifecycleStatus == null) {
            this.lifecycleStatus = RelationshipLifecycleStatus.DRAFT;
        }
        if (this.disputeStatus == null) {
            this.disputeStatus = RelationshipDisputeStatus.ACTIVE;
        }
    }
}
