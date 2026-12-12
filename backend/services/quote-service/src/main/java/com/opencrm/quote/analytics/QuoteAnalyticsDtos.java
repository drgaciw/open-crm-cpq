package com.opencrm.quote.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Immutable response & filter DTOs for DRG-501 (quote cycle analytics) and DRG-502 (discount & margin erosion report).
 */
public final class QuoteAnalyticsDtos {

    private QuoteAnalyticsDtos() {
    }

    public record CycleStatsFilter(
            Instant from,
            Instant to,
            String region,
            String dealType,
            String ownerId,
            String productId) {
    }

    public record CycleTimeSummary(
            long sampleCount,
            BigDecimal avgHours,
            BigDecimal p50Hours,
            BigDecimal p95Hours) {
    }

    public record CycleTimeGroup(
            String key,
            long quoteCount,
            long completedCount,
            BigDecimal avgHours,
            BigDecimal p50Hours,
            BigDecimal p95Hours) {
    }

    public record QuoteCycleStatsResponse(
            long totalQuotes,
            long completedQuotes,
            Map<String, Long> countsByStatus,
            Map<String, Long> countsByApprovalState,
            Map<String, Long> countsByApprovalTier,
            CycleTimeSummary overallCycleTime,
            List<CycleTimeGroup> bySegment,
            List<CycleTimeGroup> byRegion,
            List<CycleTimeGroup> byStatus) {
    }

    public record ErosionReportFilter(
            Instant from,
            Instant to,
            String region,
            String dealType,
            String currency) {
    }

    public record ErosionGroup(
            String key,
            long quoteCount,
            long lineCount,
            BigDecimal grossAmount,
            BigDecimal totalDiscountAmount,
            BigDecimal netAmount,
            BigDecimal realizedDiscountRate,
            BigDecimal guidanceDiscountRate,
            BigDecimal erosionScore,
            BigDecimal averageMarginPercent) {
    }

    public record QuarterlyErosionPoint(
            String quarter,
            long quoteCount,
            long lineCount,
            BigDecimal grossAmount,
            BigDecimal totalDiscountAmount,
            BigDecimal netAmount,
            BigDecimal realizedDiscountRate,
            BigDecimal guidanceDiscountRate,
            BigDecimal erosionScore,
            BigDecimal averageMarginPercent) {
    }

    /**
     * All monetary sums and erosion metrics for a single ISO currency.
     * Mixed currencies are never summed 1:1 across groups.
     */
    public record CurrencyErosionReport(
            String currency,
            long quoteCount,
            long lineCount,
            BigDecimal grossAmount,
            BigDecimal totalDiscountAmount,
            BigDecimal netAmount,
            BigDecimal realizedDiscountRate,
            BigDecimal guidanceDiscountRate,
            BigDecimal erosionScore,
            BigDecimal averageMarginPercent,
            List<ErosionGroup> bySegment,
            List<ErosionGroup> byRegion,
            List<ErosionGroup> byProductFamily,
            List<QuarterlyErosionPoint> quarterlyTrend) {
    }

    public record QuoteErosionReportResponse(
            long totalQuotes,
            boolean mixedCurrenciesNeverSummed,
            List<CurrencyErosionReport> currencies) {
    }
}
