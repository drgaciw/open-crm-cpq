package com.opencrm.quote.quote;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.RenewalPolicyView;
import com.opencrm.quote.client.RenewalResolveClient;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-1033 / DRG-567 (A2, T04..T06): 5-rung per-field renewal policy precedence resolver for quote-service.
 *
 * <p>Precedence order (most specific to least specific):
 * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES}.
 * Each field resolves independently from the highest-precedence rung that specifies a non-null value,
 * recording its provenance in {@link ResolvedRenewalPolicy#fieldSources()}.
 *
 * <p>Per DRG-567 / ADR D-04, {@code RULES} may ONLY supply {@code upliftPercentPoints} and may NEVER
 * supply {@code mode}, {@code basis}, {@code maxIncreasePct}, {@code maxDecreasePct}, {@code minIncreasePct},
 * {@code minUnitAmount}, {@code notAboveList}, or {@code priceAsOf}.
 *
 * <p>Fails closed without silent fallback:
 * <ul>
 *   <li>Missing {@code mode} across {@code CLAUSE > LINE > AGREEMENT > ACCOUNT} -> {@code 422 UNRESOLVED_RENEWAL_MODE}</li>
 *   <li>{@code mode = UPLIFT_PCT} with missing {@code upliftPercentPoints} across all 5 rungs -> {@code 422 UNRESOLVED_UPLIFT}</li>
 * </ul>
 */
public final class RenewalPolicyFiveRungResolver {

    public static final String UNRESOLVED_RENEWAL_MODE = "UNRESOLVED_RENEWAL_MODE";
    public static final String UNRESOLVED_UPLIFT = "UNRESOLVED_UPLIFT";
    public static final String MODE_OUT_OF_SLICE = "MODE_OUT_OF_SLICE";

    public static final String FIELD_MODE = "mode";
    public static final String FIELD_BASIS = "basis";
    public static final String FIELD_UPLIFT_PERCENT_POINTS = "upliftPercentPoints";
    public static final String FIELD_MAX_INCREASE_PCT = "maxIncreasePct";
    public static final String FIELD_MAX_DECREASE_PCT = "maxDecreasePct";
    public static final String FIELD_MIN_INCREASE_PCT = "minIncreasePct";
    public static final String FIELD_MIN_UNIT_AMOUNT = "minUnitAmount";
    public static final String FIELD_NOT_ABOVE_LIST = "notAboveList";
    public static final String FIELD_PRICE_AS_OF = "priceAsOf";

    private RenewalPolicyFiveRungResolver() {
    }

    public record FieldSource(String scopeKind, UUID policyId, int policyVersion) {
    }

    public record ResolvedRenewalPolicy(
            String mode,
            String basis,
            BigDecimal upliftPercentPoints,
            BigDecimal maxIncreasePct,
            BigDecimal maxDecreasePct,
            BigDecimal minIncreasePct,
            BigDecimal minUnitAmount,
            Boolean notAboveList,
            String priceAsOf,
            Map<String, FieldSource> fieldSources) {

        public ResolvedRenewalPolicy {
            fieldSources = fieldSources == null ? Map.of() : Map.copyOf(fieldSources);
        }

        public FieldSource sourceFor(String fieldName) {
            return fieldSources.get(fieldName);
        }

        public UUID primaryPolicyId() {
            FieldSource modeSource = fieldSources.get(FIELD_MODE);
            return modeSource == null ? null : modeSource.policyId();
        }

        public Set<UUID> contributingPolicyIds() {
            Set<UUID> ids = new LinkedHashSet<>();
            for (FieldSource source : fieldSources.values()) {
                if (source != null && source.policyId() != null) {
                    ids.add(source.policyId());
                }
            }
            return Set.copyOf(ids);
        }
    }

    public static ResolvedRenewalPolicy resolve(List<RenewalPolicyView> rungs) {
        List<RankedRung> ordered = winningRungsByScope(rungs);

        Map<String, FieldSource> sources = new LinkedHashMap<>();
        String mode = null;
        String basis = null;
        BigDecimal upliftPercentPoints = null;
        BigDecimal maxIncreasePct = null;
        BigDecimal maxDecreasePct = null;
        BigDecimal minIncreasePct = null;
        BigDecimal minUnitAmount = null;
        Boolean notAboveList = null;
        String priceAsOf = null;

        for (RankedRung entry : ordered) {
            RenewalPolicyView policy = entry.policy();
            FieldSource source = new FieldSource(entry.normalizedScope(), policy.id(), policy.policyVersion());
            boolean rulesOnly = "RULES".equals(entry.normalizedScope());

            if (!rulesOnly && mode == null && hasText(policy.mode())) {
                mode = policy.mode().trim();
                sources.put(FIELD_MODE, source);
            }
            if (!rulesOnly && basis == null && hasText(policy.basis())) {
                basis = policy.basis().trim();
                sources.put(FIELD_BASIS, source);
            }
            if (upliftPercentPoints == null && policy.upliftPercentPoints() != null) {
                upliftPercentPoints = policy.upliftPercentPoints();
                sources.put(FIELD_UPLIFT_PERCENT_POINTS, source);
            }
            if (!rulesOnly && maxIncreasePct == null && policy.maxIncreasePct() != null) {
                maxIncreasePct = policy.maxIncreasePct();
                sources.put(FIELD_MAX_INCREASE_PCT, source);
            }
            if (!rulesOnly && maxDecreasePct == null && policy.maxDecreasePct() != null) {
                maxDecreasePct = policy.maxDecreasePct();
                sources.put(FIELD_MAX_DECREASE_PCT, source);
            }
            if (!rulesOnly && minIncreasePct == null && policy.minIncreasePct() != null) {
                minIncreasePct = policy.minIncreasePct();
                sources.put(FIELD_MIN_INCREASE_PCT, source);
            }
            if (!rulesOnly && minUnitAmount == null && policy.minUnitAmount() != null) {
                minUnitAmount = policy.minUnitAmount();
                sources.put(FIELD_MIN_UNIT_AMOUNT, source);
            }
            if (!rulesOnly && notAboveList == null && policy.notAboveList() != null) {
                notAboveList = policy.notAboveList();
                sources.put(FIELD_NOT_ABOVE_LIST, source);
            }
            if (!rulesOnly && priceAsOf == null && hasText(policy.priceAsOf())) {
                priceAsOf = policy.priceAsOf().trim();
                sources.put(FIELD_PRICE_AS_OF, source);
            }
        }

        if (mode == null) {
            throw new BusinessException(
                    "Renewal policy did not resolve a mode across CLAUSE > LINE > AGREEMENT > ACCOUNT",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    UNRESOLVED_RENEWAL_MODE);
        }

        return new ResolvedRenewalPolicy(
                mode,
                basis,
                upliftPercentPoints,
                maxIncreasePct,
                maxDecreasePct,
                minIncreasePct,
                minUnitAmount,
                notAboveList,
                priceAsOf,
                sources);
    }

    /**
     * Converts CAM policy rungs into the strict {@code POST /internal/v1/pricing/renewals/resolve} wire rungs:
     * at most one rung per scope kind (highest {@code policyVersion}, tie-broken by {@code id}), in
     * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES} order, with all non-uplift fields stripped from {@code RULES}.
     */
    public static List<RenewalResolveClient.RenewalResolveRungDto> toPricingResolveRungs(List<RenewalPolicyView> rungs) {
        List<RankedRung> winners = winningRungsByScope(rungs);
        List<RenewalResolveClient.RenewalResolveRungDto> wire = new ArrayList<>(winners.size());
        for (RankedRung entry : winners) {
            RenewalPolicyView policy = entry.policy();
            String scope = entry.normalizedScope();
            String sourceId = policy.id() != null
                    ? policy.id().toString()
                    : scope + "-v" + policy.policyVersion();
            if ("RULES".equals(scope)) {
                wire.add(new RenewalResolveClient.RenewalResolveRungDto(
                        scope,
                        sourceId,
                        null,
                        null,
                        policy.upliftPercentPoints(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        trimOrNull(policy.retentionMarker()),
                        null,
                        null,
                        policy.effectiveFrom(),
                        policy.effectiveTo()));
            } else {
                if (policy.maxDecreasePct() != null) {
                    throw new BusinessException("Maximum decrease has no accepted renewal pricing contract",
                            HttpStatus.UNPROCESSABLE_CONTENT, "UNRESOLVED_BASIS");
                }
                wire.add(new RenewalResolveClient.RenewalResolveRungDto(
                        scope,
                        sourceId,
                        normalizeUpper(policy.mode()),
                        normalizeBasisForPricing(policy.basis()),
                        policy.upliftPercentPoints(),
                        policy.maxIncreasePct(),
                        policy.notAboveList(),
                        policy.notBelowExitNet(),
                        policy.minIncreasePct(),
                        policy.minUnitAmount(),
                        normalizeUpper(policy.priceAsOf()),
                        trimOrNull(policy.retentionMarker()),
                        policy.effectiveOverrideUnitAmount(),
                        policy.effectivePriceLockUntil(),
                        policy.effectiveFrom(),
                        policy.effectiveTo()));
            }
        }
        return List.copyOf(wire);
    }

    private static List<RankedRung> winningRungsByScope(List<RenewalPolicyView> rungs) {
        List<RankedRung> ordered = new ArrayList<>();
        if (rungs != null) {
            for (RenewalPolicyView rung : rungs) {
                if (rung == null || rung.scopeKind() == null) {
                    continue;
                }
                String normalizedScope = rung.scopeKind().trim().toUpperCase(Locale.ROOT);
                int rank = rankOf(normalizedScope);
                if (rank < 0) {
                    continue;
                }
                ordered.add(new RankedRung(rank, normalizedScope, rung));
            }
        }
        ordered.sort(Comparator
                .comparingInt((RankedRung rankedRung) -> rankedRung.rank())
                .thenComparing(Comparator.comparingInt((RankedRung r) -> r.policy().policyVersion()).reversed())
                .thenComparing(r -> r.policy().id() == null ? "" : r.policy().id().toString()));
        Map<String, RankedRung> byScope = new LinkedHashMap<>();
        for (RankedRung entry : ordered) {
            byScope.putIfAbsent(entry.normalizedScope(), entry);
        }
        return List.copyOf(byScope.values());
    }

    public static BigDecimal upliftFor(ResolvedRenewalPolicy resolved) {
        if (resolved == null || !hasText(resolved.mode())) {
            throw new BusinessException(
                    "Renewal policy mode is missing",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    UNRESOLVED_RENEWAL_MODE);
        }
        return switch (resolved.mode()) {
            case "SAME" -> BigDecimal.ZERO;
            case "UPLIFT_PCT" -> {
                if (resolved.upliftPercentPoints() == null) {
                    throw new BusinessException(
                            "Renewal policy uplift percent is missing across CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES",
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            UNRESOLVED_UPLIFT);
                }
                yield resolved.upliftPercentPoints();
            }
            default -> throw new BusinessException(
                    "Mode " + resolved.mode() + " is outside this slice",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    MODE_OUT_OF_SLICE);
        };
    }

    static int rankOf(String scopeKind) {
        if (scopeKind == null) {
            return -1;
        }
        return switch (scopeKind) {
            case "CLAUSE" -> 0;
            case "LINE" -> 1;
            case "AGREEMENT" -> 2;
            case "ACCOUNT" -> 3;
            case "RULES" -> 4;
            default -> -1;
        };
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String trimOrNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    private static String normalizeUpper(String value) {
        return hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : null;
    }

    static String normalizeBasisForPricing(String rawBasis) {
        String normalized = normalizeUpper(rawBasis);
        if ("EXIT_NET".equals(normalized)) {
            return "CONTRACTED_NET";
        }
        return normalized;
    }

    private record RankedRung(int rank, String normalizedScope, RenewalPolicyView policy) {
    }
}
