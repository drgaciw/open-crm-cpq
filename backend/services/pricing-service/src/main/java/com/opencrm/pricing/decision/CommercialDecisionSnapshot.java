package com.opencrm.pricing.decision;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * DRG-612 append-only commercial decision snapshot persisted in {@code pricing.commercial_decision_snapshots}.
 */
@Entity
@Table(name = "commercial_decision_snapshots", schema = "pricing")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CommercialDecisionSnapshot {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128, updatable = false)
    private String tenantId;

    @Column(name = "idempotency_key", nullable = false, length = 200, updatable = false)
    private String idempotencyKey;

    @Column(name = "quote_id", nullable = false, length = 128, updatable = false)
    private String quoteId;

    @Column(name = "quote_line_id", nullable = false, length = 128, updatable = false)
    private String quoteLineId;

    @Column(name = "policy_id", nullable = false, length = 128, updatable = false)
    private String policyId;

    @Column(name = "policy_version", nullable = false, length = 64, updatable = false)
    private String policyVersion;

    @Column(name = "pricing_mode", nullable = false, length = 64, updatable = false)
    private String pricingMode;

    @Column(name = "schedule_revision", nullable = false, updatable = false)
    private long scheduleRevision;

    @Column(name = "currency_code", nullable = false, length = 3, updatable = false)
    private String currencyCode;

    @Column(name = "confirmed_unit_price", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal confirmedUnitPrice;

    @Column(name = "confirmed_extended_amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal confirmedExtendedAmount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "inputs_json", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String inputsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "outputs_json", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String outputsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "explanations_json", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String explanationsJson;

    @Column(name = "snapshot_digest", nullable = false, length = 64, updatable = false)
    private String snapshotDigest;

    @Column(name = "actor_id", nullable = false, length = 255, updatable = false)
    private String actorId;

    @Column(name = "confirmed_at", nullable = false, updatable = false)
    private Instant confirmedAt;

    @Column(name = "retention_until", nullable = false, updatable = false)
    private Instant retentionUntil;
}
