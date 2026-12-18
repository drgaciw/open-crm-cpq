package com.opencrm.pricing.ratetier;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * DRG-337 (BC-03-12) tenant-scoped usage rate-tier schedule for quoting over an inclusive validity
 * window {@code [validFrom, validTo]} ({@code validTo == null} is open-ended).
 */
@Entity
@Table(name = "rate_tier_schedules")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class RateTierSchedule extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -4278129803341877608L;

    @Column(name = "tenant_id", nullable = false, updatable = false, length = 128)
    private String tenantId;

    @Column(name = "product_external_id", nullable = false, updatable = false)
    private String productExternalId;

    @Column(name = "metric_code", nullable = false, updatable = false, length = 100)
    private String metricCode;

    @Column(name = "currency_code", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "tier_model", nullable = false, updatable = false, length = 20)
    private RateTierModel tierModel;

    @Column(name = "unit_of_measure", updatable = false, length = 64)
    private String unitOfMeasure;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    /** Inclusive; null = open-ended. */
    @Column(name = "valid_to", updatable = false)
    private LocalDate validTo;

    @Column(name = "schedule_version", nullable = false, updatable = false)
    @Builder.Default
    private Integer scheduleVersion = 1;

    @Column(name = "description", updatable = false, length = 500)
    private String description;

    @Column(name = "rounding_policy_version", nullable = false, updatable = false, length = 16)
    @Builder.Default
    private String roundingPolicyVersion = RateTierEvaluator.DEFAULT_ROUNDING_POLICY_VERSION;

    @OneToMany(mappedBy = "schedule", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("tierOrder ASC")
    @Builder.Default
    private List<RateTier> tiers = new ArrayList<>();

    public void addTier(RateTier tier) {
        if (this.tiers == null) {
            this.tiers = new ArrayList<>();
        }
        tier.assignSchedule(this);
        this.tiers.add(tier);
    }
}
