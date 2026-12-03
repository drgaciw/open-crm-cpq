package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Advice beside the deterministic price.
 *
 * @param currentPricing the approval outcome {@code /simulate} computes for the current prices, unchanged by the
 *                       advice. The recommended prices are not applied or policy-checked; whatever price is quoted is
 *                       still evaluated by policy (BC-04).
 */
public record PriceOptimizationResponse(
        String recommendationId,
        String modelVersion,
        boolean advisory,
        String customerExternalId,
        String quoteExternalId,
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate pricingDate,
        Instant recommendedAt,
        CurrentPricing currentPricing,
        List<Line> lines) {

    public record CurrentPricing(String approvalState, String approvalTier, List<String> explanationCodes) {
    }

    /**
     * @param currentUnitPrice       the net unit price from the current rules
     * @param recommendation         null when there is no advice for the line
     * @param noRecommendationReason why there is none; null when there is advice
     */
    public record Line(
            int lineIndex,
            String productExternalId,
            int quantity,
            BigDecimal listUnitPrice,
            BigDecimal currentUnitPrice,
            PriceRecommendation recommendation,
            String noRecommendationReason) {
    }
}
