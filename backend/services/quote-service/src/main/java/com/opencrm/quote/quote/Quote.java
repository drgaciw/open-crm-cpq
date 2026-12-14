package com.opencrm.quote.quote;

import com.opencrm.common.entity.BaseEntity;
import com.opencrm.common.valueobject.Money;
import com.opencrm.quote.lineitem.QuoteLineItem;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "quotes", indexes = {
    @Index(name = "idx_quote_number", columnList = "quote_number"),
    @Index(name = "idx_quote_status", columnList = "status"),
    @Index(name = "idx_quote_deal_type", columnList = "deal_type"),
    @Index(name = "idx_quote_customer", columnList = "customer_external_id"),
    @Index(name = "idx_quote_approval", columnList = "approval_state")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class Quote extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 4437536441915114515L;

    @Column(name = "quote_number", nullable = false, unique = true, length = 50)
    private String quoteNumber;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "customer_external_id", nullable = false)
    private String customerExternalId;

    /**
     * tenantId is the Entra `tid` claim: a per-deployment value (single issuer per deployment, ADR-016), chosen by the owner on 2026-10-23 as a deliberately weak interim. It is NOT a real per-tenant id. DRG-631 publishes this same value on QuoteAccepted and inherits this limit.
     */
    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "deal_external_id")
    private String dealExternalId;

    @Column(name = "is_primary", nullable = false)
    @Builder.Default
    private boolean primary = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    @Builder.Default
    private QuoteStatus status = QuoteStatus.DRAFT;

    @Enumerated(EnumType.STRING)
    @Column(name = "deal_type", nullable = false, length = 30)
    @Builder.Default
    private DealType dealType = DealType.NEW;

    @Column(name = "subscription_type", length = 30)
    private String subscriptionType;

    @Column(name = "currency", length = 3)
    @Builder.Default
    private String currency = "USD";

    @Column(name = "region", length = 20)
    private String region;

    @Column(name = "duration_in_months")
    @Builder.Default
    private int durationInMonths = 12;

    /** Server-managed policy pin. Null means ordinary pricing, never inferred from a seller request. */
    @Column(name = "pool_version", length = 128)
    private String poolVersion;

    @Column(name = "pool_input_hash", length = 64)
    private String poolInputHash;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    /**
     * DRG-447 / BC-05-01. ValidityPeriod: the date through which this quote's pricing is valid for the customer to
     * accept. Distinct from {@link #startDate}/{@link #endDate}, which are the subscription term being quoted, not
     * the quote document's own expiration. Defaulted by {@link QuoteService#create} when the request omits it.
     */
    @Column(name = "valid_until")
    private LocalDate validUntil;

    /**
     * DRG-996 (A7): the inclusive date through which a SENT quote's offered pricing stays pinned under its
     * price guarantee. Distinct from {@link #validUntil} (quote document expiry).
     */
    @Column(name = "price_guarantee_end_date")
    private LocalDate priceGuaranteeEndDate;

    @Column(name = "target_subscription_number")
    private String targetSubscriptionNumber;

    @Column(name = "observed_revision")
    private Long observedRevision;

    @Column(name = "subscription_effective_date")
    private LocalDate subscriptionEffectiveDate;

    /** Server-authored continuation request, revalidated against the subscription before pricing/acceptance. */
    @Column(name = "continuation_request_json", columnDefinition = "TEXT")
    private String continuationRequestJson;

    /**
     * Typed continuation operation. EXTENSION and RENEWAL both persist as {@link DealType#RENEWAL};
     * this column is what keeps them distinguishable.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "continuation_operation", length = 32)
    private QuoteContinuationRequest.Operation continuationOperation;

    @Column(name = "subtotal", precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal subtotal = BigDecimal.ZERO;

    @Column(name = "total_discount", precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal totalDiscount = BigDecimal.ZERO;

    @Column(name = "total_tax", precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal totalTax = BigDecimal.ZERO;

    @Column(name = "total_amount", precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal totalAmount = BigDecimal.ZERO;

    @Column(name = "arr", precision = 19, scale = 2)
    private BigDecimal arr;

    @Column(name = "tcv", precision = 19, scale = 2)
    private BigDecimal tcv;

    @Column(name = "acv", precision = 19, scale = 2)
    private BigDecimal acv;

    @Column(name = "exit_arr", precision = 19, scale = 2)
    private BigDecimal exitArr;

    @Column(name = "ramp_schedule_stale", nullable = false)
    @Builder.Default
    private boolean rampScheduleStale = false;

    /** DRG-996: general stale-pricing flag covering both flat and ramp quotes. */
    @Column(name = "price_stale", nullable = false)
    @Builder.Default
    private boolean priceStale = false;

    /**
     * DRG-996 (A3) / DRG-1025: server-computed SHA-256 digest over canonical commercial inputs
     * (lines, quantities, unit prices, currency, agreement/price-book/policy versions).
     */
    @Column(name = "commercial_dependency_digest", length = 128)
    private String commercialDependencyDigest;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_state", length = 30)
    @Builder.Default
    private ApprovalState approvalState = ApprovalState.NONE;

    @Column(name = "approval_tier", length = 50)
    private String approvalTier;

    @Column(name = "approval_submission_id")
    private Long approvalSubmissionId;

    @Column(name = "approval_submission_version")
    private Long approvalSubmissionVersion;

    @Column(name = "pricing_waterfall_json", columnDefinition = "TEXT")
    private String pricingWaterfallJson;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "metadata", columnDefinition = "TEXT")
    private String metadata;

    @OneToMany(mappedBy = "quote", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @SQLRestriction("is_deleted = false")
    @Builder.Default
    private List<QuoteLineItem> lineItems = new ArrayList<>();
    
    @Column(name = "accepted_at")
    private Instant acceptedAt;
    
    /**
     * Synchronized total calculation - ensures quote totals match line item sums.
     * Constitutional requirement: totals must remain mathematically synchronized.
     */
    public void recalculateTotals() {
        Money subtotalMoney = Money.zero(currency);
        Money discountMoney = Money.zero(currency);
        
        for (QuoteLineItem item : lineItems) {
            if (!item.isDeleted()) {
                Money lineTotal = Money.of(item.getUnitPrice(), currency).multiply(item.getQuantity());
                Money lineDiscount = lineTotal.percentage(item.getDiscountRate());
                
                subtotalMoney = subtotalMoney.add(lineTotal);
                discountMoney = discountMoney.add(lineDiscount);
            }
        }
        
        Money taxMoney = subtotalMoney.subtract(discountMoney).percentage(BigDecimal.valueOf(10)); // 10% tax
        Money totalMoney = subtotalMoney.subtract(discountMoney).add(taxMoney);
        
        this.subtotal = subtotalMoney.getAmount();
        this.totalDiscount = discountMoney.getAmount();
        this.totalTax = taxMoney.getAmount();
        this.totalAmount = totalMoney.getAmount();
    }
    
    /**
     * State machine transition to ACCEPTED status.
     */
    public void accept() {
        if (status != QuoteStatus.DRAFT && status != QuoteStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Can only accept quotes in DRAFT or PENDING_APPROVAL status");
        }
        this.status = QuoteStatus.ACCEPTED;
        this.acceptedAt = Instant.now();
    }
    
    /**
     * Helper method to get Money objects for totals.
     */
    @Transient
    public Money getTotalAmountMoney() {
        return Money.of(totalAmount, currency);
    }
}
