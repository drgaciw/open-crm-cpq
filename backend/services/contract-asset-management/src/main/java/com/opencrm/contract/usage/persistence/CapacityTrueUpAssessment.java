package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.OverageRateMode;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;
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
 * Persisted deterministic capacity true-up assessment linked to its BC-20 audit entry hash (DRG-569).
 */
@Entity
@Table(name = "capacity_trueup_assessments")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CapacityTrueUpAssessment {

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

    @Column(name = "currency_code", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "assessment_date", nullable = false, updatable = false)
    private LocalDate assessmentDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 32)
    private TrueUpOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "winning_scope", nullable = false, updatable = false, length = 32)
    private TrueUpPolicyScope winningScope;

    @Column(name = "winning_policy_id", updatable = false)
    private UUID winningPolicyId;

    @Column(name = "winning_policy_version", updatable = false)
    private Integer winningPolicyVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "aggregation", nullable = false, updatable = false, length = 16)
    private MeasurementAggregation aggregation;

    @Column(name = "measured_usage", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal measuredUsage;

    @Column(name = "contracted_entitlement", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal contractedEntitlement;

    @Column(name = "tolerance_threshold", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal toleranceThreshold;

    @Column(name = "raw_exceedance", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal rawExceedance;

    @Column(name = "rounded_overage_units", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal roundedOverageUnits;

    @Column(name = "pack_size", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal packSize;

    @Column(name = "overage_unit_rate", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal overageUnitRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "overage_rate_mode", nullable = false, updatable = false, length = 16)
    @Builder.Default
    private OverageRateMode overageRateMode = OverageRateMode.CONTRACTED;

    @Column(name = "overage_multiplier", updatable = false, precision = 19, scale = 4)
    private BigDecimal overageMultiplier;

    @Column(name = "licence_amount", nullable = false, updatable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal licenceAmount = BigDecimal.ZERO.setScale(2);

    @Column(name = "excess_core_months", nullable = false, updatable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal excessCoreMonths = BigDecimal.ZERO.setScale(4);

    @Column(name = "backdating_amount", nullable = false, updatable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal backdatingAmount = BigDecimal.ZERO.setScale(2);

    @Column(name = "carry_forward_shortfall", nullable = false, updatable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal carryForwardShortfall = BigDecimal.ZERO.setScale(4);

    @Column(name = "true_up_amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal trueUpAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "backdating_rule", nullable = false, updatable = false, length = 32)
    private BackdatingRule backdatingRule;

    @Enumerated(EnumType.STRING)
    @Column(name = "true_down_rule", nullable = false, updatable = false, length = 32)
    private TrueDownRule trueDownRule;

    @Column(name = "snapshot_frozen", nullable = false, updatable = false)
    @Builder.Default
    private boolean snapshotFrozen = false;

    @Column(name = "snapshot_id", updatable = false)
    private UUID snapshotId;

    @Column(name = "snapshot_content_hash", updatable = false, length = 64)
    private String snapshotContentHash;

    @Column(name = "window_start", updatable = false)
    private Instant windowStart;

    @Column(name = "window_end", updatable = false)
    private Instant windowEnd;

    @Column(name = "parent_assessment_id", updatable = false)
    private UUID parentAssessmentId;

    @Column(name = "correction_approval_ref", updatable = false)
    private String correctionApprovalRef;

    @Column(name = "delta_amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal deltaAmount;

    @Column(name = "trace_digest", nullable = false, updatable = false, length = 64)
    private String traceDigest;

    @Column(name = "audit_entry_hash", updatable = false, length = 64)
    private String auditEntryHash;

    @Column(name = "assessed_at", nullable = false, updatable = false)
    private Instant assessedAt;

    @Column(name = "assessed_by", nullable = false, updatable = false, length = 255)
    private String assessedBy;

    @Version
    @Column(name = "version", nullable = false)
    private int version;
}
