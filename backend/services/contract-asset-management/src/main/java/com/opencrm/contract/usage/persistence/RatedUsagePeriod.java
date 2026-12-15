package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.UsagePeriodRateCalculator;
import com.opencrm.contract.usage.rating.UsageTierModel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Persisted, finalized period usage rating record (DRG-471 / BC-09-03).
 *
 * <p>Once persisted with {@code frozen = true}, re-rating the same
 * {@code (tenantId, subscriptionId, metricCode, billingPeriodStart, billingPeriodEnd)} is refused
 * fail-closed with HTTP {@code 409 PERIOD_FROZEN}.</p>
 */
@Entity
@Table(name = "rated_usage_periods")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RatedUsagePeriod {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "subscription_id", nullable = false, updatable = false, length = 128)
    private String subscriptionId;

    @Column(name = "contract_id", updatable = false, length = 128)
    private String contractId;

    @Column(name = "metric_code", nullable = false, updatable = false, length = 100)
    private String metricCode;

    @Column(name = "billing_period_start", nullable = false, updatable = false)
    private LocalDate billingPeriodStart;

    @Column(name = "billing_period_end", nullable = false, updatable = false)
    private LocalDate billingPeriodEnd;

    @Column(name = "total_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalQuantity;

    @Column(name = "included_record_count", nullable = false, updatable = false)
    private int includedRecordCount;

    @Column(name = "excluded_late_count", nullable = false, updatable = false)
    private int excludedLateCount;

    @Column(name = "rated_amount", nullable = false, updatable = false, precision = 21, scale = 4)
    private BigDecimal ratedAmount;

    @Column(name = "effective_unit_rate", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal effectiveUnitRate;

    @Column(name = "currency_code", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "tier_model", nullable = false, updatable = false, length = 20)
    private UsageTierModel tierModel;

    @Column(name = "rate_schedule_uuid", nullable = false, updatable = false, length = 64)
    private String rateScheduleUuid;

    @Column(name = "rate_schedule_version", nullable = false, updatable = false)
    private int rateScheduleVersion;

    @Column(name = "rounding_policy_version", nullable = false, updatable = false, length = 16)
    @Builder.Default
    private String roundingPolicyVersion = UsagePeriodRateCalculator.DEFAULT_ROUNDING_POLICY_VERSION;

    @Column(name = "frozen", nullable = false)
    @Builder.Default
    private boolean frozen = true;

    @Column(name = "trace_digest", nullable = false, updatable = false, length = 64)
    private String traceDigest;

    @Column(name = "audit_entry_hash", updatable = false, length = 64)
    private String auditEntryHash;

    @Column(name = "rated_at", nullable = false, updatable = false)
    private Instant ratedAt;

    @Column(name = "rated_by", nullable = false, updatable = false, length = 255)
    private String ratedBy;

    @Version
    @Column(name = "version", nullable = false)
    private int version;
}
