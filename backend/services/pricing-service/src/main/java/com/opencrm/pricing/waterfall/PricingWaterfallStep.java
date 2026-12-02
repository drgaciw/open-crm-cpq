package com.opencrm.pricing.waterfall;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Represents a single step in the pricing waterfall.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PricingWaterfallStep {

    private WaterfallStepType stepType;
    private String description;
    private BigDecimal amount;
    private BigDecimal runningTotal;
    private String ruleId;
    private String ruleName;
    /** Zero-based index of the priced line this step belongs to; null for quote-level steps and pre-attribution audits. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer lineIndex;
    /** Product of the priced line this step belongs to; null for quote-level steps and pre-attribution audits. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String productExternalId;
}
