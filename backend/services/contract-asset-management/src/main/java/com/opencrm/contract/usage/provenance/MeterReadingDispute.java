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
 * DRG-570 meter reading dispute. Post-freeze disputes sit beside the frozen snapshot
 * ({@code postFreeze=true}, {@code status=CREDIT_NOTE_PROPOSED}, {@code writesSnapshot=false},
 * {@code reopensSnapshot=false}, {@code applied=false}) without mutating or reopening it.
 */
@Entity
@Table(name = "meter_reading_disputes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MeterReadingDispute {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "usage_record_id", nullable = false, updatable = false)
    private UUID usageRecordId;

    @Column(name = "snapshot_id", updatable = false)
    private UUID snapshotId;

    @Column(name = "post_freeze", nullable = false, updatable = false)
    @Builder.Default
    private boolean postFreeze = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private MeterDisputeStatus status;

    @Column(name = "writes_snapshot", nullable = false)
    @Builder.Default
    private boolean writesSnapshot = false;

    @Column(name = "reopens_snapshot", nullable = false)
    @Builder.Default
    private boolean reopensSnapshot = false;

    @Column(name = "applied", nullable = false)
    @Builder.Default
    private boolean applied = false;

    @Column(name = "reason", nullable = false, columnDefinition = "text")
    private String reason;

    @Column(name = "opened_by", nullable = false, updatable = false, length = 255)
    private String openedBy;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "resolved_by", length = 255)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_note", columnDefinition = "text")
    private String resolutionNote;

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @PrePersist
    void assignDefaults() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.openedAt == null) {
            this.openedAt = Instant.now();
        }
    }
}
