package com.opencrm.contract.usage.provenance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * DRG-570 reading pinned into a {@link TrueUpMeterSnapshot}. Immutable once parent snapshot is FROZEN.
 */
@Entity
@Table(name = "trueup_meter_snapshot_readings", uniqueConstraints = @UniqueConstraint(
        name = "uq_trueup_snapshot_reading", columnNames = {"snapshot_id", "usage_record_id"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TrueUpMeterSnapshotReading {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "snapshot_id", nullable = false, updatable = false)
    private UUID snapshotId;

    @Column(name = "usage_record_id", nullable = false, updatable = false)
    private UUID usageRecordId;

    @Column(name = "pinned_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal pinnedQuantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "pinned_status", nullable = false, length = 24)
    private MeterReadingStatus pinnedStatus;

    @Column(name = "pinned_digest", nullable = false, updatable = false, length = 64)
    private String pinnedDigest;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void assignDefaults() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }
}
