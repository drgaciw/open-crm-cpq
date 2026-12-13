package com.opencrm.crm.fact;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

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
    private static final Set<String> TRACKING_QUERY_PARAMS = Set.of(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "mc_cid", "mc_eid", "ref");

    private FactScoreCalculator() {
    }

    /**
     * One scored evidence observation keyed by an optional canonical primary-observation identifier.
     */
    public record WeightedObservation(String primaryObservationKey, BigDecimal weight) {
    }

    /**
     * DRG-512 A4.1 observation carrying explicit provenance aliases ({@code primaryObservationKey},
     * {@code originSource}, {@code provenanceId}) and optional source URL for canonical deduplication.
     */
    public record ProvenanceObservation(
            String primaryObservationKey,
            String originSource,
            String provenanceId,
            String url,
            BigDecimal weight) {
    }

    /**
     * DRG-512 A4.1: deduplicates repeated references by canonical primary provenance key (falling back to
     * canonicalized URL stripping tracking params and fragments) before {@code 1 − Π(1 − wᵢ)} capped at 0.99.
     */
    public static BigDecimal scoreByProvenance(List<ProvenanceObservation> observations) {
        if (observations == null || observations.isEmpty()) {
            throw new IllegalArgumentException("At least one evidence weight is required");
        }
        List<WeightedObservation> weighted = new ArrayList<>(observations.size());
        for (ProvenanceObservation obs : observations) {
            if (obs == null) {
                throw new IllegalArgumentException("Evidence observation must not be null");
            }
            String explicit = firstNonBlank(obs.primaryObservationKey(), obs.provenanceId(), obs.originSource());
            String canonicalKey = canonicalObservationKey(explicit, obs.url());
            weighted.add(new WeightedObservation(canonicalKey, obs.weight()));
        }
        return scoreDeduplicated(weighted);
    }

    /**
     * Normalizes an explicit provenance key, or when absent, canonicalizes a source URL by lowercasing
     * scheme/host, removing trailing slashes, dropping fragments, and stripping tracking query parameters.
     */
    public static String canonicalObservationKey(String explicitKey, String url) {
        if (explicitKey != null && !explicitKey.isBlank()) {
            return "obs:" + explicitKey.trim().toLowerCase(Locale.ROOT);
        }
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() == null ? "https" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            String portPart = (port > 0 && !((scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80)))
                    ? ":" + port : "";
            String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("/+$", "");
            String query = canonicalizeQuery(uri.getRawQuery());
            return "url:" + scheme + "://" + host + portPart + path + (query.isEmpty() ? "" : "?" + query);
        } catch (IllegalArgumentException ex) {
            return "url:" + url.trim().toLowerCase(Locale.ROOT);
        }
    }

    private static String canonicalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return "";
        }
        return Arrays.stream(rawQuery.split("&"))
                .filter(p -> !p.isBlank())
                .filter(p -> {
                    int eq = p.indexOf('=');
                    String name = (eq >= 0 ? p.substring(0, eq) : p).toLowerCase(Locale.ROOT);
                    return !TRACKING_QUERY_PARAMS.contains(name);
                })
                .sorted()
                .collect(Collectors.joining("&"));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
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
