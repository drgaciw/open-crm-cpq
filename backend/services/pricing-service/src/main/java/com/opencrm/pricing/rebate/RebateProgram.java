package com.opencrm.pricing.rebate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
import java.time.LocalDate;
import java.util.UUID;

/**
 * Tenant-scoped, single-currency partner rebate program (DRG-499 / BC-16-04).
 */
@Entity
@Table(name = "rebate_programs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RebateProgram {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128, updatable = false)
    private String tenantId;

    @Column(name = "partner_id", nullable = false, length = 128, updatable = false)
    private String partnerId;

    @Column(name = "program_code", nullable = false, length = 100, updatable = false)
    private String programCode;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "rebate_type", nullable = false, length = 32, updatable = false)
    private RebateType rebateType;

    @Column(name = "rate_pct", precision = 10, scale = 4)
    private BigDecimal ratePct;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tiers_json", columnDefinition = "jsonb")
    private String tiersJson;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private RebateProgramStatus status;

    @Column(name = "created_by", nullable = false, length = 255, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
