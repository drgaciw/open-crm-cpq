package com.opencrm.crm.deal;

import com.opencrm.common.entity.BaseEntity;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.organization.Organization;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Instant;
import java.util.Map;

/**
 * Deal entity - represents a sales opportunity.
 */
@Entity
@Table(name = "deals", indexes = {
    @Index(name = "idx_deal_stage", columnList = "stage"),
    @Index(name = "idx_deal_owner", columnList = "owner_id"),
    @Index(name = "idx_deal_close_date", columnList = "expected_close_date"),
    @Index(name = "idx_deal_org", columnList = "organization_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class Deal extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 7342209529258841393L;

    @Column(name = "name", nullable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id")
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "primary_contact_id")
    private Contact primaryContact;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false)
    @Builder.Default
    private DealStage stage = DealStage.PROSPECTING;

    @Column(name = "amount")
    private BigDecimal amount;

    @Column(name = "currency")
    @Builder.Default
    private String currency = "USD";

    @Column(name = "probability")
    @Builder.Default
    private Integer probability = 10;

    @Column(name = "expected_close_date")
    private LocalDate expectedCloseDate;

    /** DRG-636: contract term in months. Amount stays TCV as entered (SQ1); null when not given. */
    @Column(name = "term_months")
    private Integer termMonths;

    @Column(name = "actual_close_date")
    private LocalDate actualCloseDate;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "owner_id")
    private String ownerId;

    @Column(name = "source_lead_id")
    private Long sourceLeadId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type")
    @Builder.Default
    private DealType type = DealType.NEW_BUSINESS;

    @Column(name = "lost_reason")
    private String lostReason;

    /**
     * Quote id recorded when an accepted quote is applied to this opportunity (DRG-485).
     * Null until {@code QuoteAcceptedDealProcessor} applies that win. {@code DealService#win} refuses to close
     * without it.
     */
    @Column(name = "accepted_quote_id", length = 255)
    private String acceptedQuoteId;

    @Column(name = "won_at")
    private Instant wonAt;

    @Column(name = "lost_at")
    private Instant lostAt;

    @Column(name = "next_step")
    private String nextStep;

    @Column(name = "next_step_date")
    private LocalDate nextStepDate;

    @Column(name = "competitors")
    private String competitors;

    @Column(name = "weighted_amount")
    private BigDecimal weightedAmount;

    /**
     * Calculate weighted amount based on probability.
     */
    /**
     * Amount in {@link #baseCurrency}, frozen at {@link #fxRate} (ADR-032). Null when not converted.
     * Set only by {@link DealCurrencyConverter}.
     */
    @Column(name = "base_amount", precision = 19, scale = 2)
    private BigDecimal baseAmount;

    @Column(name = "base_currency", length = 3)
    private String baseCurrency;

    @Column(name = "base_weighted_amount", precision = 19, scale = 2)
    private BigDecimal baseWeightedAmount;

    /** {@code baseAmount = amount * fxRate}. */
    @Column(name = "fx_rate", precision = 19, scale = 10)
    private BigDecimal fxRate;

    @Column(name = "fx_rate_as_of")
    private Instant fxRateAsOf;

    @Column(name = "fx_source", length = 30)
    private String fxSource;

    /** DRG-462: CAM contract UUID that originated this renewal opportunity (null for non-renewal deals). */
    @Column(name = "source_contract_id", length = 36)
    private String sourceContractId;

    /** DRG-462: expiring term end date of the source contract. */
    @Column(name = "source_term_end")
    private LocalDate sourceTermEnd;

    /** DRG-462: CAM {@code renewal_opportunities.id} UUID that originated this CRM renewal deal. */
    @Column(name = "renewal_opportunity_id", length = 36)
    private String renewalOpportunityId;

    /** DRG-462: unique idempotency key guarding at-most-one active renewal deal per renewal opportunity. */
    @Column(name = "renewal_dedupe_key", length = 200)
    private String renewalDedupeKey;

    @PrePersist
    @PreUpdate
    protected void calculateWeightedAmount() {
        recalculateWeightedAmounts();
    }

    /** Recomputes weighted amounts from the current probability, in deal and base currency. */
    public void recalculateWeightedAmounts() {
        if (amount != null && probability != null) {
            this.weightedAmount = weigh(amount, probability);
        }
        this.baseWeightedAmount = (baseAmount != null && probability != null) ? weigh(baseAmount, probability) : null;
    }

    private static BigDecimal weigh(BigDecimal value, int probability) {
        return value.multiply(BigDecimal.valueOf(probability)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private static final Map<DealStage, DealStage> STAGE_TRANSITIONS = Map.of(
        DealStage.PROSPECTING, DealStage.QUALIFICATION,
        DealStage.QUALIFICATION, DealStage.NEEDS_ANALYSIS,
        DealStage.NEEDS_ANALYSIS, DealStage.PROPOSAL,
        DealStage.PROPOSAL, DealStage.NEGOTIATION
    );

    /**
     * Move deal to next stage.
     */
    public void advanceStage() {
        DealStage nextStage = STAGE_TRANSITIONS.get(this.stage);
        if (nextStage == null) {
            throw new IllegalStateException("Cannot advance from stage: " + this.stage);
        }
        this.stage = nextStage;
        updateProbabilityByStage();
    }

    /**
     * Mark deal as won.
     */
    public void markWon() {
        this.stage = DealStage.WON;
        this.probability = 100;
        this.wonAt = Instant.now();
        this.actualCloseDate = LocalDate.now();
    }

    /**
     * Mark deal as lost.
     */
    public void markLost(String reason) {
        this.stage = DealStage.LOST;
        this.probability = 0;
        this.lostReason = reason;
        this.lostAt = Instant.now();
        this.actualCloseDate = LocalDate.now();
    }

    /**
     * Update probability based on stage. Package-visible so DealService.update applies the same
     * stage-derived probability as Advance when the edit form changes an open stage (H-CRM-039).
     */
    void updateProbabilityByStage() {
        this.probability = switch (this.stage) {
            case PROSPECTING -> 10;
            case QUALIFICATION -> 20;
            case NEEDS_ANALYSIS -> 40;
            case PROPOSAL -> 60;
            case NEGOTIATION -> 80;
            case WON -> 100;
            case LOST -> 0;
        };
    }
}
