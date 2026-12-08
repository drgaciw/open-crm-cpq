package com.opencrm.pricing.ratetier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * One contiguous bracket belonging to a {@link RateTierSchedule} (DRG-337).
 */
@Entity
@Table(name = "rate_tiers")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RateTier {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "schedule_id", nullable = false, updatable = false)
    private RateTierSchedule schedule;

    @Column(name = "tier_order", nullable = false, updatable = false)
    private Integer tierOrder;

    @Column(name = "lower_bound", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal lowerBound;

    @Column(name = "upper_bound", updatable = false, precision = 19, scale = 4)
    private BigDecimal upperBound;

    @Column(name = "unit_rate", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitRate;

    @Column(name = "flat_fee", nullable = false, updatable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal flatFee = BigDecimal.ZERO.setScale(2);

    void assignSchedule(RateTierSchedule schedule) {
        this.schedule = schedule;
    }
}
