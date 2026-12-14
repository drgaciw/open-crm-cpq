package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * DRG-569 pure, deterministic capacity true-up policy calculator.
 *
 * <p>Implements owner-signed-off {@code DEC-013} and {@code DEC-016} rules:
 * <ul>
 *   <li>Strict 5-rung hierarchy precedence: {@code CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT},
 *       falling back to {@link TrueUpPolicyRule#defaults(BigDecimal)} when no candidate policies exist.</li>
 *   <li>Rolling measurement window {@code [assessmentDate.minusMonths(windowMonths), assessmentDate]}
 *       (default 9 months) with {@code PEAK} (default), {@code AVERAGE} (with {@code OQ8-A} whole-unit
 *       rounding defaulting {@code true}), {@code SUM}, {@code P95} (nearest-rank), or {@code END_OF_PERIOD}.</li>
 *   <li>Frozen snapshot guard: {@code snapshotFrozen == true} returns {@link TrueUpOutcome#FROZEN_SKIPPED}
 *       with zero licence, backdating, shortfall, and {@code trueUpAmount = 0.00}.</li>
 *   <li>Tolerance threshold {@code entitlement * (1 + tolerancePct / 100)} and exact {@link BigDecimal}
 *       ceiling pack rounding {@code ceil(rawExceedance / packSize) * packSize}.</li>
 *   <li>{@link OverageRateMode}: {@code CONTRACTED}, fail-closed {@code LIST}, and {@code MULTIPLIER}.</li>
 *   <li>{@link BackdatingRule}: exact single-round arrears
 *       {@code excessCoreMonths * annualMaintenanceRate / 12} (scale 2 {@code HALF_UP}) gated behind tolerance.</li>
 *   <li>{@link TrueDownRule#NEVER} guarantees zero negative credits; {@link TrueDownRule#AT_RENEWAL}
 *       surfaces non-credit {@code carryForwardShortfall} when {@code measuredUsage < entitlement}.</li>
 *   <li>Deterministic 64-character lowercase hex SHA-256 {@code traceDigest} invariant across input
 *       observation and candidate-policy ordering.</li>
 * </ul>
 */
public final class CapacityTrueUpPolicyCalculator {

    public static final int QUANTITY_SCALE = 4;
    public static final int RATE_SCALE = 4;
    public static final int AMOUNT_SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(QUANTITY_SCALE, ROUNDING);
    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(AMOUNT_SCALE, ROUNDING);

    private static final Comparator<TrueUpPolicyRule> POLICY_PRECEDENCE = Comparator
            .comparingInt((TrueUpPolicyRule r) -> r.scope().ordinal())
            .thenComparing(Comparator.comparingInt((TrueUpPolicyRule trueUpPolicyRule) -> trueUpPolicyRule.policyVersion()).reversed())
            .thenComparing(trueUpPolicyRule -> trueUpPolicyRule.policyId(), Comparator.nullsLast(Comparator.naturalOrder()));

    private static final Comparator<UsageObservation> CANONICAL_OBSERVATION_ORDER = Comparator
            .comparing((UsageObservation usageObservation) -> usageObservation.usageRecordId(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.windowStart(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.windowEnd(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.quantity(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.lateArrival());

    private static final Comparator<UsageObservation> CHRONOLOGICAL_OBSERVATION_ORDER = Comparator
            .comparing((UsageObservation usageObservation) -> usageObservation.windowStart(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.windowEnd(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(usageObservation -> usageObservation.usageRecordId(), Comparator.nullsLast(Comparator.naturalOrder()));

    private static final Comparator<UsageObservation> END_OF_PERIOD_ORDER = Comparator
            .comparing((UsageObservation usageObservation) -> usageObservation.windowEnd(), Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(usageObservation -> usageObservation.windowStart(), Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(usageObservation -> usageObservation.usageRecordId(), Comparator.nullsLast(Comparator.naturalOrder()));

    private CapacityTrueUpPolicyCalculator() {
    }

    /** Resolves the winning policy from candidates using strict 5-rung precedence. */
    public static TrueUpPolicyRule resolveWinningPolicy(List<TrueUpPolicyRule> candidatePolicies) {
        if (candidatePolicies == null || candidatePolicies.isEmpty()) {
            return TrueUpPolicyRule.defaults(BigDecimal.ZERO);
        }
        List<TrueUpPolicyRule> valid = new ArrayList<>();
        for (TrueUpPolicyRule rule : candidatePolicies) {
            if (rule == null) {
                continue;
            }
            validatePolicy(rule);
            valid.add(rule);
        }
        if (valid.isEmpty()) {
            return TrueUpPolicyRule.defaults(BigDecimal.ZERO);
        }
        valid.sort(POLICY_PRECEDENCE);
        return valid.getFirst();
    }

    /** Deterministically evaluates capacity true-up entitlement, exceedance, pack rounding, arrears, and charge. */
    public static CapacityTrueUpResult evaluate(CapacityTrueUpInput input) {
        return evaluate(input, false);
    }

    /** For new terms without a signed cliff exception. Never infer the mode from the usage quantity. */
    public static CapacityTrueUpResult evaluateNewTerms(CapacityTrueUpInput input) {
        return evaluate(input, true);
    }

    private static CapacityTrueUpResult evaluate(CapacityTrueUpInput input, boolean excessOnly) {
        if (input == null) {
            throw UsageRatingException.invalidInput("CapacityTrueUpInput is required");
        }
        if (input.contractedEntitlement() == null || input.contractedEntitlement().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidQuantity("contractedEntitlement must be non-negative");
        }
        if (input.assessmentDate() == null) {
            throw UsageRatingException.invalidInput("assessmentDate is required");
        }
        if (input.currencyCode() == null || input.currencyCode().isBlank()) {
            throw UsageRatingException.invalidInput("currencyCode is required");
        }

        TrueUpPolicyRule winner = resolveWinningPolicy(input.candidatePolicies());
        BigDecimal entitlement = input.contractedEntitlement().setScale(QUANTITY_SCALE, ROUNDING);
        BigDecimal tolerancePct = winner.tolerancePct().setScale(RATE_SCALE, ROUNDING);
        BigDecimal packSize = winner.packSize().setScale(QUANTITY_SCALE, ROUNDING);
        OverageRateMode rateMode = winner.overageRateMode();
        BigDecimal effectiveOverageUnitRate = resolveEffectiveOverageRate(winner);
        BigDecimal resolvedMultiplier = rateMode == OverageRateMode.MULTIPLIER
                ? winner.overageMultiplier().setScale(RATE_SCALE, ROUNDING)
                : null;
        BigDecimal normalizedAnnualMaintenanceRate = winner.annualMaintenanceRate() == null
                ? null
                : winner.annualMaintenanceRate().setScale(RATE_SCALE, ROUNDING);
        boolean wholeUnitRounding = Boolean.TRUE.equals(winner.wholeUnitRounding());

        BigDecimal toleranceFactor = BigDecimal.ONE.add(tolerancePct.divide(HUNDRED, 8, ROUNDING));
        BigDecimal toleranceThreshold = entitlement.multiply(toleranceFactor).setScale(QUANTITY_SCALE, ROUNDING);

        LocalDate windowStartDate = input.assessmentDate().minusMonths(winner.measurementWindowMonths());
        Instant windowStartInstant = windowStartDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant windowEndExclusive = input.assessmentDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<UsageObservation> rawObservations = input.observations() == null ? List.of() : input.observations();
        List<UsageObservation> included = new ArrayList<>();
        for (UsageObservation obs : rawObservations) {
            validateObservation(obs);
            boolean overlapsWindow = obs.windowEnd().isAfter(windowStartInstant)
                    && obs.windowStart().isBefore(windowEndExclusive);
            if (overlapsWindow) {
                included.add(obs);
            }
        }
        included.sort(CANONICAL_OBSERVATION_ORDER);

        BigDecimal measuredUsage = aggregate(winner.aggregation(), wholeUnitRounding, included);

        TrueUpOutcome outcome;
        BigDecimal rawExceedance;
        BigDecimal roundedOverageUnits;
        BigDecimal licenceAmount;
        BigDecimal excessCoreMonths = ZERO_QTY;
        BigDecimal backdatingAmount = ZERO_AMOUNT;
        BigDecimal carryForwardShortfall = ZERO_QTY;

        if (input.snapshotFrozen()) {
            outcome = TrueUpOutcome.FROZEN_SKIPPED;
            rawExceedance = ZERO_QTY;
            roundedOverageUnits = ZERO_QTY;
            licenceAmount = ZERO_AMOUNT;
        } else if (measuredUsage.compareTo(entitlement) <= 0) {
            outcome = TrueUpOutcome.NO_EXCEEDANCE;
            rawExceedance = ZERO_QTY;
            roundedOverageUnits = ZERO_QTY;
            licenceAmount = ZERO_AMOUNT;
            if (winner.trueDownRule() == TrueDownRule.AT_RENEWAL && measuredUsage.compareTo(entitlement) < 0) {
                carryForwardShortfall = entitlement.subtract(measuredUsage).setScale(QUANTITY_SCALE, ROUNDING);
            }
        } else if (measuredUsage.compareTo(toleranceThreshold) <= 0) {
            outcome = TrueUpOutcome.WITHIN_TOLERANCE;
            rawExceedance = excessOnly ? ZERO_QTY : measuredUsage.subtract(entitlement).setScale(QUANTITY_SCALE, ROUNDING);
            roundedOverageUnits = ZERO_QTY;
            licenceAmount = ZERO_AMOUNT;
        } else {
            outcome = TrueUpOutcome.TRUE_UP_REQUIRED;
            BigDecimal basis = excessOnly ? toleranceThreshold : entitlement;
            rawExceedance = measuredUsage.subtract(basis).setScale(QUANTITY_SCALE, ROUNDING);
            BigDecimal packs = rawExceedance.divide(packSize, 0, RoundingMode.CEILING);
            roundedOverageUnits = packs.multiply(packSize).setScale(QUANTITY_SCALE, ROUNDING);
            licenceAmount = roundedOverageUnits.multiply(effectiveOverageUnitRate).setScale(AMOUNT_SCALE, ROUNDING);

            if ((winner.backdatingRule() == BackdatingRule.FROM_FIRST_EXCEEDANCE
                    || winner.backdatingRule() == BackdatingRule.FROM_WINDOW_START)
                    && normalizedAnnualMaintenanceRate != null
                    && normalizedAnnualMaintenanceRate.compareTo(BigDecimal.ZERO) > 0) {
                excessCoreMonths = computeExcessCoreMonths(
                        winner.backdatingRule(), included, basis, toleranceThreshold);
                backdatingAmount = excessCoreMonths
                        .multiply(normalizedAnnualMaintenanceRate)
                        .divide(TWELVE, AMOUNT_SCALE, ROUNDING);
            }
        }

        BigDecimal trueUpAmount = licenceAmount.add(backdatingAmount).setScale(AMOUNT_SCALE, ROUNDING);

        String traceDigest = computeTraceDigest(
                input, winner, included, entitlement, toleranceThreshold,
                measuredUsage, rawExceedance, roundedOverageUnits, packSize,
                rateMode, resolvedMultiplier, effectiveOverageUnitRate,
                normalizedAnnualMaintenanceRate, wholeUnitRounding,
                licenceAmount, excessCoreMonths, backdatingAmount,
                carryForwardShortfall, trueUpAmount, outcome, excessOnly);

        return new CapacityTrueUpResult(
                outcome,
                winner.scope(),
                winner.policyId(),
                winner.policyVersion(),
                winner.aggregation(),
                measuredUsage,
                entitlement,
                toleranceThreshold,
                rawExceedance,
                roundedOverageUnits,
                packSize,
                effectiveOverageUnitRate,
                trueUpAmount,
                input.currencyCode(),
                winner.backdatingRule(),
                winner.trueDownRule(),
                traceDigest,
                rateMode,
                resolvedMultiplier,
                licenceAmount,
                excessCoreMonths,
                backdatingAmount,
                carryForwardShortfall);
    }

    private static BigDecimal resolveEffectiveOverageRate(TrueUpPolicyRule winner) {
        return switch (winner.overageRateMode()) {
            case CONTRACTED -> winner.overageUnitRate().setScale(RATE_SCALE, ROUNDING);
            case LIST -> winner.listUnitRate().setScale(RATE_SCALE, ROUNDING);
            case MULTIPLIER -> winner.overageUnitRate()
                    .multiply(winner.overageMultiplier())
                    .setScale(RATE_SCALE, ROUNDING);
        };
    }

    private static BigDecimal computeExcessCoreMonths(
            BackdatingRule rule,
            List<UsageObservation> included,
            BigDecimal entitlement,
            BigDecimal toleranceThreshold) {
        List<UsageObservation> chronological = new ArrayList<>(included);
        chronological.sort(CHRONOLOGICAL_OBSERVATION_ORDER);
        boolean active = (rule == BackdatingRule.FROM_WINDOW_START);
        BigDecimal totalExcess = ZERO_QTY;
        for (UsageObservation obs : chronological) {
            BigDecimal qty = obs.quantity().setScale(QUANTITY_SCALE, ROUNDING);
            if (!active && qty.compareTo(toleranceThreshold) > 0) {
                active = true;
            }
            if (active && qty.compareTo(entitlement) > 0) {
                totalExcess = totalExcess.add(qty.subtract(entitlement));
            }
        }
        return totalExcess.setScale(QUANTITY_SCALE, ROUNDING);
    }

    private static BigDecimal aggregate(
            MeasurementAggregation aggregation,
            boolean wholeUnitRounding,
            List<UsageObservation> included) {
        if (included.isEmpty()) {
            return ZERO_QTY;
        }
        return switch (aggregation) {
            case PEAK -> {
                BigDecimal peak = ZERO_QTY;
                for (UsageObservation obs : included) {
                    BigDecimal qty = obs.quantity().setScale(QUANTITY_SCALE, ROUNDING);
                    if (qty.compareTo(peak) > 0) {
                        peak = qty;
                    }
                }
                yield peak;
            }
            case SUM -> {
                BigDecimal sum = ZERO_QTY;
                for (UsageObservation obs : included) {
                    sum = sum.add(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING));
                }
                yield sum.setScale(QUANTITY_SCALE, ROUNDING);
            }
            case AVERAGE -> {
                BigDecimal sum = ZERO_QTY;
                for (UsageObservation obs : included) {
                    sum = sum.add(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING));
                }
                if (wholeUnitRounding) {
                    yield sum.divide(BigDecimal.valueOf(included.size()), 0, ROUNDING)
                            .setScale(QUANTITY_SCALE, ROUNDING);
                }
                yield sum.divide(BigDecimal.valueOf(included.size()), QUANTITY_SCALE, ROUNDING);
            }
            case P95 -> {
                List<BigDecimal> quantities = new ArrayList<>(included.size());
                for (UsageObservation obs : included) {
                    quantities.add(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING));
                }
                quantities.sort((left, right) -> left.compareTo(right));
                int n = quantities.size();
                int rank = (95 * n + 99) / 100;
                int index = Math.min(n - 1, Math.max(0, rank - 1));
                yield quantities.get(index).setScale(QUANTITY_SCALE, ROUNDING);
            }
            case END_OF_PERIOD -> {
                List<UsageObservation> ordered = new ArrayList<>(included);
                ordered.sort(END_OF_PERIOD_ORDER);
                yield ordered.getFirst().quantity().setScale(QUANTITY_SCALE, ROUNDING);
            }
        };
    }

    private static void validatePolicy(TrueUpPolicyRule rule) {
        if (rule.scope() == null) {
            throw UsageRatingException.invalidPolicy("TrueUpPolicyRule scope is required");
        }
        if (rule.aggregation() == null) {
            throw UsageRatingException.invalidPolicy("TrueUpPolicyRule aggregation is required");
        }
        if (rule.measurementWindowMonths() < 1) {
            throw UsageRatingException.invalidPolicy("measurementWindowMonths must be >= 1");
        }
        if (rule.tolerancePct() == null || rule.tolerancePct().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidPolicy("tolerancePct must be non-negative");
        }
        if (rule.packSize() == null || rule.packSize().compareTo(BigDecimal.ZERO) <= 0) {
            throw UsageRatingException.invalidPolicy("packSize must be strictly positive");
        }
        if (rule.backdatingRule() == null) {
            throw UsageRatingException.invalidPolicy("backdatingRule is required");
        }
        if (rule.trueDownRule() == null) {
            throw UsageRatingException.invalidPolicy("trueDownRule is required");
        }
        if (rule.overageMultiplier() != null && rule.overageMultiplier().compareTo(BigDecimal.ZERO) <= 0) {
            throw UsageRatingException.invalidPolicy("overageMultiplier must be strictly positive");
        }
        if (rule.listUnitRate() != null && rule.listUnitRate().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidPolicy("listUnitRate must be non-negative");
        }
        if (rule.annualMaintenanceRate() != null && rule.annualMaintenanceRate().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidPolicy("annualMaintenanceRate must be non-negative");
        }
        switch (rule.overageRateMode()) {
            case CONTRACTED -> {
                if (rule.overageUnitRate() == null || rule.overageUnitRate().compareTo(BigDecimal.ZERO) < 0) {
                    throw UsageRatingException.invalidPolicy("overageUnitRate must be non-negative");
                }
            }
            case LIST -> {
                if (rule.listUnitRate() == null || rule.listUnitRate().compareTo(BigDecimal.ZERO) < 0) {
                    throw UsageRatingException.invalidPolicy(
                            "listUnitRate must be provided and non-negative when overageRateMode is LIST");
                }
                if (rule.overageUnitRate() != null && rule.overageUnitRate().compareTo(BigDecimal.ZERO) < 0) {
                    throw UsageRatingException.invalidPolicy("overageUnitRate must be non-negative");
                }
            }
            case MULTIPLIER -> {
                if (rule.overageUnitRate() == null || rule.overageUnitRate().compareTo(BigDecimal.ZERO) < 0) {
                    throw UsageRatingException.invalidPolicy("overageUnitRate must be non-negative");
                }
                if (rule.overageMultiplier() == null || rule.overageMultiplier().compareTo(BigDecimal.ZERO) <= 0) {
                    throw UsageRatingException.invalidPolicy(
                            "overageMultiplier must be strictly positive when overageRateMode is MULTIPLIER");
                }
            }
        }
    }

    private static void validateObservation(UsageObservation obs) {
        if (obs == null) {
            throw UsageRatingException.invalidInput("UsageObservation must not be null");
        }
        if (obs.quantity() == null || obs.quantity().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidQuantity("Observation quantity must be non-negative");
        }
        if (obs.windowStart() == null || obs.windowEnd() == null) {
            throw UsageRatingException.invalidInput("Observation windowStart and windowEnd are required");
        }
        if (!obs.windowEnd().isAfter(obs.windowStart())) {
            throw UsageRatingException.invalidInput("Observation windowEnd must be strictly after windowStart");
        }
    }

    private static String computeTraceDigest(
            CapacityTrueUpInput input,
            TrueUpPolicyRule winner,
            List<UsageObservation> sortedIncluded,
            BigDecimal entitlement,
            BigDecimal toleranceThreshold,
            BigDecimal measuredUsage,
            BigDecimal rawExceedance,
            BigDecimal roundedOverageUnits,
            BigDecimal packSize,
            OverageRateMode rateMode,
            BigDecimal resolvedMultiplier,
            BigDecimal effectiveOverageUnitRate,
            BigDecimal annualMaintenanceRate,
            boolean wholeUnitRounding,
            BigDecimal licenceAmount,
            BigDecimal excessCoreMonths,
            BigDecimal backdatingAmount,
            BigDecimal carryForwardShortfall,
            BigDecimal trueUpAmount,
            TrueUpOutcome outcome,
            boolean excessOnly) {
        StringBuilder canonical = new StringBuilder(640);
        canonical.append(excessOnly ? "drg1019-excess-v1|" : "drg569-v2|")
                .append(uuidOrEmpty(input.tenantId())).append('|')
                .append(nullSafe(input.subscriptionId())).append('|')
                .append(nullSafe(input.contractId())).append('|')
                .append(nullSafe(input.metricCode())).append('|')
                .append(nullSafe(input.currencyCode())).append('|')
                .append(input.assessmentDate()).append('|')
                .append(input.snapshotFrozen()).append('|')
                .append(winner.scope().name()).append('|')
                .append(uuidOrEmpty(winner.policyId())).append('|')
                .append(winner.policyVersion()).append('|')
                .append(winner.aggregation().name()).append('|')
                .append(wholeUnitRounding).append('|')
                .append(winner.measurementWindowMonths()).append('|')
                .append(winner.tolerancePct().setScale(RATE_SCALE, ROUNDING).toPlainString()).append('|')
                .append(packSize.toPlainString()).append('|')
                .append(rateMode.name()).append('|')
                .append(decimalOrEmpty(resolvedMultiplier)).append('|')
                .append(decimalOrEmpty(winner.listUnitRate() == null ? null : winner.listUnitRate().setScale(RATE_SCALE, ROUNDING))).append('|')
                .append(effectiveOverageUnitRate.toPlainString()).append('|')
                .append(decimalOrEmpty(annualMaintenanceRate)).append('|')
                .append(winner.backdatingRule().name()).append('|')
                .append(winner.trueDownRule().name()).append('|')
                .append(outcome.name()).append('|')
                .append(entitlement.toPlainString()).append('|')
                .append(toleranceThreshold.toPlainString()).append('|')
                .append(measuredUsage.toPlainString()).append('|')
                .append(rawExceedance.toPlainString()).append('|')
                .append(roundedOverageUnits.toPlainString()).append('|')
                .append(licenceAmount.toPlainString()).append('|')
                .append(excessCoreMonths.toPlainString()).append('|')
                .append(backdatingAmount.toPlainString()).append('|')
                .append(carryForwardShortfall.toPlainString()).append('|')
                .append(trueUpAmount.toPlainString());

        canonical.append("|OBS:");
        for (UsageObservation obs : sortedIncluded) {
            canonical.append('[')
                    .append(uuidOrEmpty(obs.usageRecordId())).append(',')
                    .append(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING).toPlainString()).append(',')
                    .append(obs.windowStart()).append(',')
                    .append(obs.windowEnd()).append(',')
                    .append(obs.lateArrival())
                    .append(']');
        }

        return UsagePeriodRateCalculator.sha256Hex(canonical.toString());
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String uuidOrEmpty(UUID id) {
        return id == null ? "" : id.toString();
    }

    private static String decimalOrEmpty(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }
}
