package com.opencrm.contract.renewal;

import com.opencrm.contract.domain.documents.DocumentAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Durable renewal opportunity ledger row owned by CAM ({@code renewal_opportunities}, V1_29).
 * Never exposed directly at the HTTP boundary (ADR-006).
 */
@Entity
@Table(name = "renewal_opportunities")
@Getter
@Setter
@NoArgsConstructor
@SuperBuilder
public class RenewalOpportunity extends DocumentAuditedEntity {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "contract_id", nullable = false, updatable = false)
    private UUID contractId;

    @Column(name = "contract_number", nullable = false, length = 128)
    private String contractNumber;

    @Column(name = "customer_account_id", nullable = false, updatable = false)
    private UUID customerAccountId;

    @Column(name = "customer_external_id", length = 100)
    private String customerExternalId;

    @Column(name = "current_end_date", nullable = false, updatable = false)
    private LocalDate currentEndDate;

    @Column(name = "renewal_start_date", nullable = false)
    private LocalDate renewalStartDate;

    @Column(name = "renewal_end_date", nullable = false)
    private LocalDate renewalEndDate;

    @Column(name = "renewal_term_months", nullable = false)
    private Integer renewalTermMonths;

    @Column(name = "currency_code", nullable = false, length = 3)
    private String currencyCode;

    @Column(name = "prior_arr", nullable = false, precision = 19, scale = 2)
    private BigDecimal priorArr;

    @Column(name = "uplifted_arr", nullable = false, precision = 19, scale = 2)
    private BigDecimal upliftedArr;

    @Column(name = "uplift_mode", nullable = false, length = 40)
    private String upliftMode;

    @Column(name = "uplift_percent_points", precision = 7, scale = 4)
    private BigDecimal upliftPercentPoints;

    @Column(name = "uplift_basis", nullable = false, length = 40)
    private String upliftBasis;

    @Column(name = "uplift_precedence_level", nullable = false, length = 32)
    private String upliftPrecedenceLevel;

    @Column(name = "cap_applied", nullable = false)
    private boolean capApplied;

    @Column(name = "floor_applied", nullable = false)
    private boolean floorApplied;

    @Column(name = "renewal_policy_id")
    private UUID renewalPolicyId;

    @Column(name = "renewal_policy_version")
    private Integer renewalPolicyVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private RenewalOpportunityStatus status;

    @PrePersist
    void assignIdIfAbsent() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }
}
