package com.opencrm.pricing.waterfall;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.opencrm.pricing.pooling.PoolEvidence;
import com.opencrm.pricing.ramp.PricedPeriod;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Result for a single line item after pricing execution.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PricingLineResult {

    private String productExternalId;
    private String lineItemType;
    private Integer quantity;
    private BigDecimal listPrice;
    private BigDecimal unitPrice;
    private BigDecimal discountRate;
    private BigDecimal discountAmount;
    private BigDecimal surchargeAmount;
    private BigDecimal finalPrice;
    private List<String> explanationCodes;
    /** Serialized key-sorted so replay output is byte-stable regardless of insertion order (DRG-943). */
    @JsonPropertyOrder(alphabetic = true)
    private Map<String, Object> metadata;

    /** Priced ramp periods. Omitted on a flat line. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<PricedPeriod> pricedPeriods;

    /** Set by the server when the line was priced from a contracted price; omitted otherwise. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private ContractedUnitPrice contractedPrice;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private PoolEvidence pool;
}
