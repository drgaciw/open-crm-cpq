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
 * <p>Implements owner-signed-off {@code DEC-013} rules:
 * <ul>
 *   <li>Strict 5-rung hierarchy precedence: {@code CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT},
 *       falling back to {@link TrueUpPolicyRule#defaults(BigDecimal)} when no candidate policies exist.</li>
 *   <li>Rolling measurement window {@code [assessmentDate.minusMonths(windowMonths), assessmentDate]}
 *       (default 9 months) with {@code PEAK} (default), {@code AVERAGE}, or {@code SUM} aggregation.</li>
 *   <li>Frozen snapshot guard: {@code snapshotFrozen == true} returns {@link TrueUpOutcome#FROZEN_SKIPPED}
 *       with {@code trueUpAmount = 0.00} and zero retroactive mutation.</li>
 *   <li>Tolerance threshold {@code entitlement * (1 + tolerancePct / 100)} and exact {@link BigDecimal}
 *       ceiling pack rounding {@code ceil(rawExceedance / packSize) * packSize}.</li>
 *   <li>{@code trueDown = NEVER} guarantees zero negative credits when {@code measuredUsage <= entitlement}.</li>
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
    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(QUANTITY_SCALE, ROUNDING);
    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(AMOUNT_SCALE, ROUNDING);

    private static final Comparator<TrueUpPolicyRule> POLICY_PRECEDENCE = Comparator
            .comparingInt((TrueUpPolicyRule r) -> r.scope().ordinal())
            .thenComparing(Comparator.comparingInt(TrueUpPolicyRule::policyVersion).reversed())
            .thenComparing(TrueUpPolicyRule::policyId, Comparator.nullsLast(Comparator.naturalOrder()));

    private static final Comparator<UsageObservation> CANONICAL_OBSERVATION_ORDER = Comparator
            .comparing(UsageObservation::usageRecordId, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(UsageObservation::windowStart, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(UsageObservation::windowEnd, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(UsageObservation::quantity, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(UsageObservation::lateArrival);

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

    /** Deterministically evaluates capacity true-up entitlement, exceedance, pack rounding, and charge. */
    public static CapacityTrueUpResult evaluate(CapacityTrueUpInput input) {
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
        BigDecimal overageUnitRate = winner.overageUnitRate().setScale(RATE_SCALE, ROUNDING);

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

        BigDecimal measuredUsage = aggregate(winner.aggregation(), included);

        TrueUpOutcome outcome;
        BigDecimal rawExceedance;
        BigDecimal roundedOverageUnits;
        BigDecimal trueUpAmount;

        if (input.snapshotFrozen()) {
            outcome = TrueUpOutcome.FROZEN_SKIPPED;
            rawExceedance = ZERO_QTY;
            roundedOverageUnits = ZERO_QTY;
            trueUpAmount = ZERO_AMOUNT;
        } else if (measuredUsage.compareTo(entitlement) <= 0) {
            outcome = TrueUpOutcome.NO_EXCEEDANCE;
            rawExceedance = ZERO_QTY;
            roundedOverageUnits = ZERO_QTY;
            trueUpAmount = ZERO_AMOUNT;
        } else if (measuredUsage.compareTo(toleranceThreshold) <= 0) {
            outcome = TrueUpOutcome.WITHIN_TOLERANCE;
            rawExceedance = measuredUsage.subtract(entitlement).setScale(QUANTITY_SCALE, ROUNDING);
            roundedOverageUnits = ZERO_QTY;
            trueUpAmount = ZERO_AMOUNT;
        } else {
            outcome = TrueUpOutcome.TRUE_UP_REQUIRED;
            rawExceedance = measuredUsage.subtract(entitlement).setScale(QUANTITY_SCALE, ROUNDING);
            BigDecimal packs = rawExceedance.divide(packSize, 0, RoundingMode.CEILING);
            roundedOverageUnits = packs.multiply(packSize).setScale(QUANTITY_SCALE, ROUNDING);
            trueUpAmount = roundedOverageUnits.multiply(overageUnitRate).setScale(AMOUNT_SCALE, ROUNDING);
        }

        String traceDigest = computeTraceDigest(
                input, winner, included, entitlement, toleranceThreshold,
                measuredUsage, rawExceedance, roundedOverageUnits, packSize,
                overageUnitRate, trueUpAmount, outcome);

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
                overageUnitRate,
                trueUpAmount,
                input.currencyCode(),
                winner.backdatingRule(),
                winner.trueDownRule(),
                traceDigest);
    }

    private static BigDecimal aggregate(MeasurementAggregation aggregation, List<UsageObservation> included) {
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
                yield sum.divide(BigDecimal.valueOf(included.size()), QUANTITY_SCALE, ROUNDING);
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
        if (rule.overageUnitRate() == null || rule.overageUnitRate().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidPolicy("overageUnitRate must be non-negative");
        }
        if (rule.backdatingRule() == null) {
            throw UsageRatingException.invalidPolicy("backdatingRule is required");
        }
        if (rule.trueDownRule() == null) {
            throw UsageRatingException.invalidPolicy("trueDownRule is required");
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
            BigDecimal overageUnitRate,
            BigDecimal trueUpAmount,
            TrueUpOutcome outcome) {
        StringBuilder canonical = new StringBuilder(512);
        canonical.append("drg569-v1|")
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
                .append(winner.measurementWindowMonths()).append('|')
                .append(winner.tolerancePct().setScale(RATE_SCALE, ROUNDING).toPlainString()).append('|')
                .append(packSize.toPlainString()).append('|')
                .append(overageUnitRate.toPlainString()).append('|')
                .append(winner.backdatingRule().name()).append('|')
                .append(winner.trueDownRule().name()).append('|')
                .append(outcome.name()).append('|')
                .append(entitlement.toPlainString()).append('|')
                .append(toleranceThreshold.toPlainString()).append('|')
                .append(measuredUsage.toPlainString()).append('|')
                .append(rawExceedance.toPlainString()).append('|')
                .append(roundedOverageUnits.toPlainString()).append('|')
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
}
