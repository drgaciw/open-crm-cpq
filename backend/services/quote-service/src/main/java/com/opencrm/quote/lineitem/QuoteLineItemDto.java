package com.opencrm.quote.lineitem;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.quote.client.PricedPeriodView;
import com.opencrm.quote.ramp.RampScheduleDto;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class QuoteLineItemDto {

    private Long id;
    private String uuid;
    private String productExternalId;
    private String productName;
    private String productType;
    private String lineItemType;
    private int quantity;
    private String unitOfMeasure;
    private BigDecimal listPrice;
    private BigDecimal unitPrice;
    private BigDecimal discountRate;
    private BigDecimal discountAmount;
    private BigDecimal netPrice;
    private BigDecimal extendedAmount;
    private String billingFrequency;
    private int sortOrder;
    /** DRG-448. Stable line number on the quote. */
    private Integer lineNumber;
    /** DRG-448. Frozen configuration the line references, when it has one. */
    private String configurationHash;
    /** DRG-448. GroupLines label, when the line is grouped. */
    private String groupName;
    private String pricingExplanationCode;
    /** Server policy version from the last calculate. Absent when no managed policy applied. */
    private String pricingRevision;
    /** Server explanation, rule, or skip reason. Absent when pricing recorded none. */
    private String pricingReason;
    /** DRG-449. Cost-basis margin from the last calculate, as a fraction (0.35 = 35%); null when none. */
    private BigDecimal marginFraction;
    private String notes;
    private RampScheduleDto schedule;
    /** Priced ramp periods from calculate. Same fields as {@link PricedPeriodView}. */
    private List<PricedPeriodView> pricedPeriods;
    private String sourceSubscriptionLineUuid;
    private com.opencrm.quote.ramp.HybridMigrationContext hybridMigration;
    private com.opencrm.common.event.dto.QuoteAcceptedEvent.ProrationSnapshot initialProration;
    private Instant createdAt;
    private Instant updatedAt;
    private Long version;
}
