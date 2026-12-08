package com.opencrm.product.relationship;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * DRG-599 append-only dispute audit row. Immutability is also enforced by the PostgreSQL
 * {@code trg_product_rel_dispute_audit_immutable} trigger (SQLSTATE 42501).
 */
@Entity
@Table(name = "product_relationship_dispute_audit")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductRelationshipDisputeAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, unique = true, length = 36, updatable = false)
    private String uuid;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "relationship_id", nullable = false, updatable = false)
    private Long relationshipId;

    @Column(name = "relationship_version", nullable = false, updatable = false)
    private Integer relationshipVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 32, updatable = false)
    private DisputeAuditEventType eventType;

    @Column(name = "actor_id", nullable = false, length = 128, updatable = false)
    private String actorId;

    @Column(name = "actor_roles", length = 255, updatable = false)
    private String actorRoles;

    @Column(name = "from_status", length = 16, updatable = false)
    private String fromStatus;

    @Column(name = "to_status", length = 16, updatable = false)
    private String toStatus;

    @Column(name = "reason", columnDefinition = "text", updatable = false)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.uuid == null) {
            this.uuid = UUID.randomUUID().toString();
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }
}
