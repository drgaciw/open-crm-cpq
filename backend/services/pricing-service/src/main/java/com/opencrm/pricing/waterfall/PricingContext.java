package com.opencrm.pricing.waterfall;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Context for pricing execution.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PricingContext {

    private String customerExternalId;
    private String quoteExternalId;
    private List<PricingLineRequest> lineItems;
    private String region;
    private String currency;
    @JsonDeserialize(using = ExactPricingIntegerDeserializer.class)
    private Integer durationInMonths;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
    private LocalDate termStartDate;
    /** Date the pricing is as of: selects the rule set and anchors ramp periods. Today when absent (DRG-433). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
    private LocalDate pricingDate;
    private String subscriptionType; // NEW, AMENDMENT, RENEWAL
    /** Serialized key-sorted so replay output is byte-stable regardless of insertion order (DRG-943). */
    @JsonPropertyOrder(alphabetic = true)
    private Map<String, Object> metadata;
}
