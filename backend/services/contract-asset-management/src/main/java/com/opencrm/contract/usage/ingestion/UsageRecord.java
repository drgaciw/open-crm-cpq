package com.opencrm.contract.usage.ingestion;

import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.MeterSourceKind;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable idempotent usage meter reading preserving true measurement window timestamps
 * ({@code windowStart}, {@code windowEnd}) even for late-arriving records (DRG-470 / BC-09-02).
 */
@Entity
@Table(name = "usage_records")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UsageRecord {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 200)
    private String idempotencyKey;

    @Column(name = "payload_digest", nullable = false, updatable = false, length = 64)
    private String payloadDigest;

    @Column(name = "subscription_id", nullable = false, updatable = false, length = 128)
    private String subscriptionId;

    @Column(name = "contract_id", updatable = false, length = 128)
    private String contractId;

    @Column(name = "metric_code", nullable = false, updatable = false, length = 100)
    private String metricCode;

    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_of_measure", nullable = false, updatable = false, length = 64)
    private String unitOfMeasure;

    @Column(name = "window_start", nullable = false, updatable = false)
    private Instant windowStart;

    @Column(name = "window_end", nullable = false, updatable = false)
    private Instant windowEnd;

    @Column(name = "ingested_at", nullable = false, updatable = false)
    private Instant ingestedAt;

    @Column(name = "late_arrival", nullable = false, updatable = false)
    @Builder.Default
    private boolean lateArrival = false;

    @Column(name = "source_system", nullable = false, updatable = false, length = 128)
    private String sourceSystem;

    @Column(name = "source_reference", updatable = false, length = 255)
    private String sourceReference;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 255)
    private String createdBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "reading_status", nullable = false, length = 24)
    @Builder.Default
    private MeterReadingStatus readingStatus = MeterReadingStatus.PROVISIONAL;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", nullable = false, length = 32, updatable = false)
    @Builder.Default
    private MeterSourceKind sourceKind = MeterSourceKind.INTERNAL_TELEMETRY;

    @Column(name = "attested_by", length = 255)
    private String attestedBy;

    @Column(name = "attested_at")
    private Instant attestedAt;

    @Column(name = "attestation_method", length = 64)
    private String attestationMethod;

    @Column(name = "supersedes_record_id", updatable = false)
    private UUID supersedesRecordId;

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @PrePersist
    void ensureProvenanceDefaults() {
        if (this.readingStatus == null) {
            this.readingStatus = MeterReadingStatus.PROVISIONAL;
        }
        if (this.sourceKind == null) {
            this.sourceKind = MeterSourceKind.INTERNAL_TELEMETRY;
        }
    }

    public void markAttested(String actorId, Instant attestedTimestamp, String method) {
        this.readingStatus = MeterReadingStatus.ATTESTED;
        this.attestedBy = actorId;
        this.attestedAt = attestedTimestamp;
        this.attestationMethod = method;
    }

    public void markDisputed() {
        this.readingStatus = MeterReadingStatus.DISPUTED;
    }

    public void markCorrected() {
        if (this.readingStatus == MeterReadingStatus.CORRECTED) {
            throw new IllegalStateException("UsageRecord " + id + " is already CORRECTED");
        }
        this.readingStatus = MeterReadingStatus.CORRECTED;
    }
}
