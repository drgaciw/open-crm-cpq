package com.opencrm.contract.usage.ingestion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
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

    @Version
    @Column(name = "version", nullable = false)
    private int version;
}
