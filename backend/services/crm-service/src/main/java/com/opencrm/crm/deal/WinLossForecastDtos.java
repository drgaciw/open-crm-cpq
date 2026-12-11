package com.opencrm.crm.deal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read-only DTOs for DRG-503 (BC-17-04) win/loss correlation and ADR-032 base-currency pipeline forecasting.
 */
public final class WinLossForecastDtos {

    private WinLossForecastDtos() {
    }

    public record WinLossSummaryResponse(
            String tenantId,
            String baseCurrency,
            long totalClosedDeals,
            long wonCount,
            long lostCount,
            BigDecimal overallWinRate,
            BigDecimal wonBaseAmount,
            BigDecimal lostBaseAmount,
            long unconvertedClosedCount,
            BigDecimal averageWinCycleDays,
            BigDecimal averageLossCycleDays,
            List<CorrelationBucket> bySegment,
            List<CorrelationBucket> byDealType,
            List<CorrelationBucket> byAmountBand,
            List<CorrelationBucket> byOwner,
            List<LossReasonBucket> byLossReason) {
        public WinLossSummaryResponse {
            bySegment = bySegment == null ? List.of() : List.copyOf(bySegment);
            byDealType = byDealType == null ? List.of() : List.copyOf(byDealType);
            byAmountBand = byAmountBand == null ? List.of() : List.copyOf(byAmountBand);
            byOwner = byOwner == null ? List.of() : List.copyOf(byOwner);
            byLossReason = byLossReason == null ? List.of() : List.copyOf(byLossReason);
        }
    }

    public record CorrelationBucket(
            String dimensionValue,
            long wonCount,
            long lostCount,
            BigDecimal winRate,
            BigDecimal wonBaseAmount,
            BigDecimal averageCycleDays,
            long unconvertedCount) {
    }

    public record LossReasonBucket(
            String reason,
            long lostCount,
            BigDecimal lostBaseAmount,
            long unconvertedCount) {
    }

    public record PipelineForecastResponse(
            String tenantId,
            String baseCurrency,
            long openDealCount,
            long unconvertedOpenCount,
            BigDecimal unweightedPipelineBaseAmount,
            BigDecimal weightedForecastBaseAmount,
            BigDecimal historicalAdjustedForecastBaseAmount,
            BigDecimal historicalWinRateApplied,
            List<StageForecastBucket> byStage,
            Instant generatedAt) {
        public PipelineForecastResponse {
            byStage = byStage == null ? List.of() : List.copyOf(byStage);
        }
    }

    public record StageForecastBucket(
            DealStage stage,
            long dealCount,
            long unconvertedCount,
            BigDecimal stageProbability,
            BigDecimal unweightedBaseAmount,
            BigDecimal weightedBaseAmount) {
    }
}
