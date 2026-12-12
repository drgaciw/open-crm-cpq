package com.opencrm.crm.fact;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Server-side evidence score from ADR-028 D-02: {@code 1 − Π(1 − wᵢ)}, capped at 0.99.
 * The model never supplies this number.
 *
 * <p>DRG-513 A4.1: {@link #scoreDeduplicated(List)} groups evidence by normalized primary observation key
 * before multiplying complements so repeated syndication of one primary observation never inflates support.
 */
public final class FactScoreCalculator {

    public static final BigDecimal CAP = new BigDecimal("0.99");
    private static final int SCALE = 4;

    private FactScoreCalculator() {
    }

    /**
     * One scored evidence observation keyed by an optional canonical primary-observation identifier.
     */
    public record WeightedObservation(String primaryObservationKey, BigDecimal weight) {
    }

    /**
     * DRG-513 A4.1: deduplicates repeated references to the same non-blank {@code primaryObservationKey}
     * (case-insensitive, trimmed) before combining independent sources via {@code 1 − Π(1 − wᵢ)} capped at 0.99.
     * Observations without a key remain distinct independent entries.
     */
    public static BigDecimal scoreDeduplicated(List<WeightedObservation> observations) {
        if (observations == null || observations.isEmpty()) {
            throw new IllegalArgumentException("At least one evidence weight is required");
        }
        Map<String, BigDecimal> deduplicated = new LinkedHashMap<>();
        int unkeyedIndex = 0;
        for (WeightedObservation obs : observations) {
            if (obs == null) {
                throw new IllegalArgumentException("Evidence observation must not be null");
            }
            BigDecimal weight = validateWeight(obs.weight());
            String rawKey = obs.primaryObservationKey();
            String key = (rawKey == null || rawKey.isBlank())
                    ? "__unkeyed__" + (unkeyedIndex++)
                    : "obs:" + rawKey.trim().toLowerCase(Locale.ROOT);
            deduplicated.merge(key, weight, (existing, candidate) ->
                    candidate.compareTo(existing) > 0 ? candidate : existing);
        }
        return score(new ArrayList<>(deduplicated.values()));
    }

    public static BigDecimal score(List<BigDecimal> weights) {
        if (weights == null || weights.isEmpty()) {
            throw new IllegalArgumentException("At least one evidence weight is required");
        }
        BigDecimal product = BigDecimal.ONE;
        for (BigDecimal weight : weights) {
            validateWeight(weight);
            product = product.multiply(BigDecimal.ONE.subtract(weight));
        }
        BigDecimal score = BigDecimal.ONE.subtract(product);
        if (score.compareTo(CAP) > 0) {
            score = CAP;
        }
        return score.setScale(SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal validateWeight(BigDecimal weight) {
        if (weight == null
                || weight.compareTo(BigDecimal.ZERO) < 0
                || weight.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Evidence weight must be between 0 and 1");
        }
        return weight;
    }
}
