package com.opencrm.pricing.rebate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Append-only rebate accrual ledger row (DRG-499 / BC-16-04).
 * Database triggers prohibit UPDATE, DELETE, and TRUNCATE (SQLSTATE 42501).
 */
@Entity
@Table(name = "rebate_accruals")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RebateAccrual {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128, updatable = false)
    private String tenantId;

    @Column(name = "program_id", nullable = false, updatable = false)
    private UUID programId;

    @Column(name = "partner_id", nullable = false, length = 128, updatable = false)
    private String partnerId;

    @Column(name = "contract_id", nullable = false, length = 128, updatable = false)
    private String contractId;

    @Column(name = "idempotency_key", nullable = false, length = 200, updatable = false)
    private String idempotencyKey;

    @Column(name = "eligible_amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal eligibleAmount;

    @Column(name = "accrued_amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal accruedAmount;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "applied_rate_pct", nullable = false, precision = 10, scale = 4, updatable = false)
    private BigDecimal appliedRatePct;

    @Column(name = "accrued_at", nullable = false, updatable = false)
    private Instant accruedAt;

    @Column(name = "recorded_by", nullable = false, length = 255, updatable = false)
    private String recordedBy;
}
