package com.opencrm.quote.lineitem;

import com.opencrm.common.entity.BaseEntity;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.ramp.QuoteRampStep;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "quote_line_items", indexes = {
    @Index(name = "idx_line_item_quote_id", columnList = "quote_id"),
    @Index(name = "idx_line_item_product", columnList = "product_external_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class QuoteLineItem extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 4983414280021821591L;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "quote_id", nullable = false)
    private Quote quote;

    @Column(name = "product_external_id", nullable = false)
    private String productExternalId;

    @Column(name = "product_name")
    private String productName;

    @Column(name = "product_type", length = 50)
    private String productType;

    @Column(name = "line_item_type", length = 50)
    private String lineItemType;

    @Column(name = "quantity", nullable = false)
    @Builder.Default
    private int quantity = 1;

    @Column(name = "unit_of_measure", length = 50)
    private String unitOfMeasure;

    @Column(name = "list_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal listPrice;

    @Column(name = "unit_price", precision = 19, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "discount_rate", precision = 10, scale = 4)
    @Builder.Default
    private BigDecimal discountRate = BigDecimal.ZERO;

    @Column(name = "discount_amount", precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "net_price", precision = 19, scale = 2)
    private BigDecimal netPrice;

    @Column(name = "extended_amount", precision = 19, scale = 2)
    private BigDecimal extendedAmount;

    @Column(name = "billing_frequency", length = 20)
    private String billingFrequency;

    @Column(name = "sort_order")
    @Builder.Default
    private int sortOrder = 0;

    /**
     * DRG-448. Stable number of the line on its quote: assigned once at AddLine (highest ever assigned plus one,
     * removed lines included), never reused or renumbered, and copied unchanged into a revision copy. Null only for
     * a row written by a binary that predates V1_23.
     */
    @Column(name = "line_number", updatable = false)
    private Integer lineNumber;

    /** DRG-448. Lowercase-hex SHA-256 of the frozen configuration this line references; null when unconfigured. */
    @Column(name = "configuration_hash", length = 64, updatable = false)
    private String configurationHash;

    /** Server-only flat service interval and catalog bundle assignment. */
    @Column(name = "service_start")
    private java.time.LocalDate serviceStart;

    @Column(name = "service_end_exclusive")
    private java.time.LocalDate serviceEndExclusive;

    @Column(name = "pool_bundle_id", length = 128)
    private String poolBundleId;

    /** Persisted GroupLines label; a pricing scope only for a managed QUOTE_GROUP schedule. */
    @Column(name = "group_name", length = 100)
    private String groupName;

    @Column(name = "pricing_explanation_code", length = 100)
    private String pricingExplanationCode;

    /**
     * DRG-449. Cost-basis margin pricing returned for this line at the last calculate, as a fraction (0.35 = 35%).
     * Null when pricing derived none (placeholder margin source, missing cost) or the line is unpriced.
     */
    @Column(name = "margin_fraction", precision = 12, scale = 6)
    private java.math.BigDecimal marginFraction;

    @Column(name = "pricing_waterfall_json", columnDefinition = "TEXT")
    private String pricingWaterfallJson;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "metadata", columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "source_subscription_line_uuid")
    private String sourceSubscriptionLineUuid;

    @Column(name = "hybrid_migration_json", columnDefinition = "TEXT")
    private String hybridMigrationJson;

    /** Verified actual-days initial interval; never a zero-month authored ramp step. */
    @Column(name = "initial_proration_json", columnDefinition = "TEXT")
    private String initialProrationJson;

    /** Display-only escalator inputs. Priced rows live in {@link #rampSteps}. */
    @Column(name = "ramp_escalator_start_price", precision = 19, scale = 4)
    private BigDecimal rampEscalatorStartPrice;

    @Column(name = "ramp_escalator_mode", length = 20)
    private String rampEscalatorMode;

    @Column(name = "ramp_escalator_amount", precision = 19, scale = 4)
    private BigDecimal rampEscalatorAmount;

    @Column(name = "ramp_escalator_every_months")
    private Integer rampEscalatorEveryMonths;

    /** Null preserves legacy compound growth. */
    @Column(name = "ramp_escalator_compounding")
    private Boolean rampEscalatorCompounding;

    @OneToMany(mappedBy = "lineItem", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sequence ASC")
    @SQLRestriction("is_deleted = false")
    @Builder.Default
    private List<QuoteRampStep> rampSteps = new ArrayList<>();
}
