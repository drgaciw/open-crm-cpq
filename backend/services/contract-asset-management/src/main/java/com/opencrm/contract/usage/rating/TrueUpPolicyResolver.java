package com.opencrm.contract.usage.rating;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DRG-1034 (Pricing A4 / F6) deterministic per-field policy precedence resolver and combined-policy validator.
 *
 * <p>Resolves EVERY policy field independently across the 5-rung hierarchy
 * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT}, recording exact winning provenance in
 * {@code fieldSources}, defaulting new contracts to {@link TrueUpPricingMode#EXCESS_ONLY} /
 * {@link TrueDownRule#NEVER} / {@link BackdatingRule#NONE}, and validating combined policy invariants
 * (including requiring a non-blank {@code signedExceptionRef} for {@link TrueUpPricingMode#CLIFF}).</p>
 */
public final class TrueUpPolicyResolver {

    public static final String SIGNED_EXCEPTION_REQUIRED_FOR_CLIFF = "SIGNED_EXCEPTION_REQUIRED_FOR_CLIFF";
    public static final String INVALID_COMBINED_TRUEUP_POLICY = "INVALID_COMBINED_TRUEUP_POLICY";

    private static final BigDecimal ZERO_RATE = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal ONE_PACK = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);

    private static final Comparator<PolicyFieldOverride> RUNG_ORDER = Comparator
            .comparingInt((PolicyFieldOverride o) -> o.scope().ordinal())
            .thenComparing(Comparator.comparingInt(PolicyFieldOverride::policyVersion).reversed())
            .thenComparing(PolicyFieldOverride::sourceRef, Comparator.nullsLast(Comparator.naturalOrder()));

    private TrueUpPolicyResolver() {
    }

    /**
     * Nullable per-field policy overrides contributed by one scope rung ({@code CLAUSE..DEFAULT}).
     */
    public record PolicyFieldOverride(
            UUID policyId,
            int policyVersion,
            TrueUpPolicyScope scope,
            String sourceRef,
            TrueUpPricingMode pricingMode,
            String signedExceptionRef,
            MeasurementAggregation aggregation,
            Boolean wholeUnitRounding,
            Integer measurementWindowMonths,
            BigDecimal tolerancePct,
            BigDecimal packSize,
            BigDecimal overageUnitRate,
            BackdatingRule backdatingRule,
            TrueDownRule trueDownRule,
            OverageRateMode overageRateMode,
            BigDecimal overageMultiplier,
            BigDecimal listUnitRate,
            BigDecimal annualMaintenanceRate) {
    }

    public record ResolvedTrueUpPolicy(
            TrueUpPolicyRule effectiveRule,
            TrueUpPricingMode pricingMode,
            String signedExceptionRef,
            String roundingRule,
            Map<String, String> fieldSources) {
    }

    /**
     * Resolves all policy fields independently across {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT}
     * and validates the resulting combined policy fail-closed.
     */
    public static ResolvedTrueUpPolicy resolvePerField(
            List<PolicyFieldOverride> layers,
            boolean newContractTerms) {
        List<PolicyFieldOverride> ordered = new ArrayList<>();
        if (layers != null) {
            for (PolicyFieldOverride layer : layers) {
                if (layer != null) {
                    if (layer.scope() == null) {
                        throw invalidCombined("Policy override scope is required");
                    }
                    ordered.add(layer);
                }
            }
        }
        ordered.sort(RUNG_ORDER);

        Map<String, String> sources = new LinkedHashMap<>();

        PolicyFieldOverride primary = ordered.isEmpty() ? null : ordered.getFirst();
        UUID policyId = primary != null && primary.policyId() != null
                ? primary.policyId()
                : UUID.nameUUIDFromBytes("default-trueup-policy".getBytes());
        int policyVersion = primary != null && primary.policyVersion() > 0 ? primary.policyVersion() : 1;
        TrueUpPolicyScope winningScope = primary != null ? primary.scope() : TrueUpPolicyScope.DEFAULT;

        TrueUpPricingMode pricingMode = pick(ordered, PolicyFieldOverride::pricingMode,
                TrueUpPricingMode.EXCESS_ONLY, "pricingMode", sources);
        String signedExceptionRef = pick(ordered, PolicyFieldOverride::signedExceptionRef,
                null, "signedExceptionRef", sources);
        MeasurementAggregation aggregation = pick(ordered, PolicyFieldOverride::aggregation,
                MeasurementAggregation.PEAK, "aggregation", sources);
        Boolean wholeUnitRounding = pick(ordered, PolicyFieldOverride::wholeUnitRounding,
                Boolean.TRUE, "wholeUnitRounding", sources);
        Integer windowMonths = pick(ordered, PolicyFieldOverride::measurementWindowMonths,
                TrueUpPolicyRule.DEFAULT_MEASUREMENT_WINDOW_MONTHS, "measurementWindowMonths", sources);
        BigDecimal tolerancePct = pick(ordered, PolicyFieldOverride::tolerancePct,
                ZERO_RATE, "tolerancePct", sources);
        BigDecimal packSize = pick(ordered, PolicyFieldOverride::packSize,
                ONE_PACK, "packSize", sources);
        BigDecimal overageUnitRate = pick(ordered, PolicyFieldOverride::overageUnitRate,
                ZERO_RATE, "overageUnitRate", sources);
        BackdatingRule backdatingRule = pick(ordered, PolicyFieldOverride::backdatingRule,
                BackdatingRule.NONE, "backdatingRule", sources);
        TrueDownRule trueDownRule = pick(ordered, PolicyFieldOverride::trueDownRule,
                TrueDownRule.NEVER, "trueDownRule", sources);
        OverageRateMode rateMode = pick(ordered, PolicyFieldOverride::overageRateMode,
                OverageRateMode.CONTRACTED, "overageRateMode", sources);
        BigDecimal multiplier = pick(ordered, PolicyFieldOverride::overageMultiplier,
                null, "overageMultiplier", sources);
        BigDecimal listUnitRate = pick(ordered, PolicyFieldOverride::listUnitRate,
                null, "listUnitRate", sources);
        BigDecimal annualMaintRate = pick(ordered, PolicyFieldOverride::annualMaintenanceRate,
                null, "annualMaintenanceRate", sources);

        // Combined policy validation
        if (pricingMode == TrueUpPricingMode.CLIFF) {
            if (signedExceptionRef == null || signedExceptionRef.isBlank()) {
                throw new BusinessException(
                        "CLIFF true-up pricing mode requires a non-blank signedExceptionRef; new contract terms default to EXCESS_ONLY",
                        HttpStatus.UNPROCESSABLE_CONTENT, SIGNED_EXCEPTION_REQUIRED_FOR_CLIFF);
            }
        }
        if (newContractTerms && pricingMode == TrueUpPricingMode.EXCESS_ONLY && backdatingRule != BackdatingRule.NONE) {
            throw invalidCombined(
                    "Default EXCESS_ONLY new contract terms disallow backdating (" + backdatingRule + ") without an explicit signed exception");
        }
        if (windowMonths < 1) {
            throw invalidCombined("measurementWindowMonths must be >= 1");
        }
        if (tolerancePct.compareTo(BigDecimal.ZERO) < 0) {
            throw invalidCombined("tolerancePct must be non-negative");
        }
        if (packSize.compareTo(BigDecimal.ZERO) <= 0) {
            throw invalidCombined("packSize must be strictly positive");
        }
        if (overageUnitRate.compareTo(BigDecimal.ZERO) < 0) {
            throw invalidCombined("overageUnitRate must be non-negative");
        }
        if (rateMode == OverageRateMode.LIST && (listUnitRate == null || listUnitRate.compareTo(BigDecimal.ZERO) < 0)) {
            throw invalidCombined("listUnitRate is required when overageRateMode is LIST");
        }
        if (rateMode == OverageRateMode.MULTIPLIER && (multiplier == null || multiplier.compareTo(BigDecimal.ZERO) <= 0)) {
            throw invalidCombined("positive overageMultiplier is required when overageRateMode is MULTIPLIER");
        }

        TrueUpPolicyRule rule = new TrueUpPolicyRule(
                policyId,
                policyVersion,
                winningScope,
                aggregation,
                windowMonths,
                tolerancePct.setScale(4, RoundingMode.HALF_UP),
                packSize.setScale(4, RoundingMode.HALF_UP),
                overageUnitRate.setScale(4, RoundingMode.HALF_UP),
                backdatingRule,
                trueDownRule,
                rateMode,
                multiplier,
                listUnitRate,
                annualMaintRate,
                wholeUnitRounding);

        String roundingRule = buildRoundingRuleLabel(aggregation, Boolean.TRUE.equals(wholeUnitRounding), packSize);
        return new ResolvedTrueUpPolicy(rule, pricingMode, signedExceptionRef, roundingRule, Map.copyOf(sources));
    }

    private static <T> T pick(
            List<PolicyFieldOverride> ordered,
            java.util.function.Function<PolicyFieldOverride, T> getter,
            T defaultValue,
            String fieldName,
            Map<String, String> sources) {
        for (PolicyFieldOverride layer : ordered) {
            T val = getter.apply(layer);
            if (val != null) {
                String ref = (layer.sourceRef() == null || layer.sourceRef().isBlank())
                        ? ("v" + Math.max(1, layer.policyVersion()))
                        : layer.sourceRef().strip();
                sources.put(fieldName, layer.scope().name() + ":" + ref);
                return val;
            }
        }
        sources.put(fieldName, "DEFAULT:system-baseline");
        return defaultValue;
    }

    private static String buildRoundingRuleLabel(
            MeasurementAggregation aggregation,
            boolean wholeUnitRounding,
            BigDecimal packSize) {
        String aggPart = aggregation.name() + (wholeUnitRounding ? "_WHOLE_UNIT_HALF_UP" : "_EXACT_SCALE_4");
        return aggPart + "+CEILING_PACK(" + packSize.stripTrailingZeros().toPlainString() + ")";
    }

    private static BusinessException invalidCombined(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, INVALID_COMBINED_TRUEUP_POLICY);
    }
}
