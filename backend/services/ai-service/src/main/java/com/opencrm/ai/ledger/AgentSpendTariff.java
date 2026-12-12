package com.opencrm.ai.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * DRG-523 (A7.3, A7.4): Versioned exact {@link BigDecimal} tariff table for AI provider spend metering.
 * Performs strictly fixed-decimal arithmetic (9 fractional digits, {@link RoundingMode#HALF_UP}; zero double math)
 * and keeps shared-input, question-token, and output-token counts separate for auditability.
 */
public record AgentSpendTariff(
        String tariffVersion,
        String providerKind,
        String currency,
        BigDecimal inputPerMillionUsd,
        BigDecimal outputPerMillionUsd) {

    public static final int COST_SCALE = 9;
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    /** A7.3: Gemini batch tariff — USD 0.10 per 1M input tokens, USD 0 output tokens. */
    public static final AgentSpendTariff GEMINI_BATCH_V1 = new AgentSpendTariff(
            "gemini-batch-v1", "GEMINI", "USD",
            new BigDecimal("0.10"), BigDecimal.ZERO);

    /** A7.4: Jev tariff — USD 0.042 per 1M input tokens, USD 0 output tokens before gateway fees. */
    public static final AgentSpendTariff JEV_V1 = new AgentSpendTariff(
            "jev-v1", "JEV", "USD",
            new BigDecimal("0.042"), BigDecimal.ZERO);

    public AgentSpendTariff {
        Objects.requireNonNull(tariffVersion, "tariffVersion");
        Objects.requireNonNull(providerKind, "providerKind");
        currency = (currency == null || currency.isBlank()) ? "USD" : currency.strip();
        Objects.requireNonNull(inputPerMillionUsd, "inputPerMillionUsd");
        Objects.requireNonNull(outputPerMillionUsd, "outputPerMillionUsd");
        if (inputPerMillionUsd.signum() < 0 || outputPerMillionUsd.signum() < 0) {
            throw new IllegalArgumentException("Tariff rates must be non-negative");
        }
    }

    public MeteredCost meter(long sharedInputTokens, long questionTokens, long outputTokens, BigDecimal gatewayFeeUsd) {
        if (sharedInputTokens < 0 || questionTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("Token counts must be non-negative");
        }
        BigDecimal fee = gatewayFeeUsd == null
                ? BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.HALF_UP)
                : gatewayFeeUsd.setScale(COST_SCALE, RoundingMode.HALF_UP);
        if (fee.signum() < 0) {
            throw new IllegalArgumentException("gatewayFeeUsd must be non-negative");
        }

        long totalInputTokens = Math.addExact(sharedInputTokens, questionTokens);
        BigDecimal inputCost = BigDecimal.valueOf(totalInputTokens)
                .multiply(inputPerMillionUsd)
                .divide(ONE_MILLION, COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal outputCost = BigDecimal.valueOf(outputTokens)
                .multiply(outputPerMillionUsd)
                .divide(ONE_MILLION, COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal directCost = inputCost.add(outputCost).setScale(COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalCost = directCost.add(fee).setScale(COST_SCALE, RoundingMode.HALF_UP);

        return new MeteredCost(
                sharedInputTokens,
                questionTokens,
                totalInputTokens,
                outputTokens,
                directCost,
                fee,
                totalCost);
    }

    public record MeteredCost(
            long sharedInputTokens,
            long questionTokens,
            long inputTokens,
            long outputTokens,
            BigDecimal directCostUsd,
            BigDecimal gatewayFeeUsd,
            BigDecimal totalCostWithFeesUsd) {
    }
}
