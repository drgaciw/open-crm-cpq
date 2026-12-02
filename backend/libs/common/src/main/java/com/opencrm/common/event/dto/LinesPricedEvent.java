package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Event published when PriceLines prices the lines of a configuration (DRG-433 / BC-03-03).
 * Topic: cpq.pricing.lines.priced
 * Publisher: pricing-service
 *
 * <p>{@code configurationHash} is as supplied by the caller; pricing-service does not verify it. The waterfall steps
 * are in the BC-20 audit entry for {@code pricingId}, not on the wire.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class LinesPricedEvent {
    private String pricingId;
    private String configurationHash;
    private String customerExternalId;
    private String quoteExternalId;
    private String currencyCode;
    private Integer durationInMonths;
    private LocalDate pricingDate;
    private Instant pricedAt;
    private BigDecimal totalAmount;
    private String approvalState;
    private List<Line> lines;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Line {
        private int lineIndex;
        private String productExternalId;
        private int quantity;
        private BigDecimal finalAmount;
    }
}
