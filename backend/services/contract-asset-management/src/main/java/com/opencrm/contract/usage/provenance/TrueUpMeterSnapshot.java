package com.opencrm.contract.usage.provenance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * DRG-570 true-up meter snapshot. Once {@code status = FROZEN}, database trigger
 * {@code trg_trueup_meter_snapshots_frozen_immutable} refuses every UPDATE/DELETE (SQLSTATE 42501).
 */
@Entity
@Table(name = "trueup_meter_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TrueUpMeterSnapshot {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "contract_id", nullable = false, updatable = false)
    private UUID contractId;

    @Column(name = "subscription_id", nullable = false, updatable = false, length = 128)
    private String subscriptionId;

    @Column(name = "metric_code", nullable = false, updatable = false, length = 100)
    private String metricCode;

    @Column(name = "window_start", nullable = false, updatable = false)
    private Instant windowStart;

    @Column(name = "window_end", nullable = false, updatable = false)
    private Instant windowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    @Builder.Default
    private TrueUpSnapshotStatus status = TrueUpSnapshotStatus.OPEN;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "frozen_at")
    private Instant frozenAt;

    @Column(name = "frozen_by", length = 255)
    private String frozenBy;

    @Column(name = "policy_version", nullable = false, updatable = false, length = 64)
    private String policyVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 255)
    private String createdBy;

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @PrePersist
    void assignDefaults() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.status == null) {
            this.status = TrueUpSnapshotStatus.OPEN;
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }
}
