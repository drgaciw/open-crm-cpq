package com.opencrm.pricing.waterfall;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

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
    private Integer durationInMonths;
    private String subscriptionType; // NEW, AMENDMENT, RENEWAL
    /** Serialized key-sorted so replay output is byte-stable regardless of insertion order (DRG-943). */
    @JsonPropertyOrder(alphabetic = true)
    private Map<String, Object> metadata;
}
