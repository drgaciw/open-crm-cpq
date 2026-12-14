package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Pure deterministic BC-09 renewal uplift calculator (DRG-462 / DRG-1033 A2 / Accepted
 * {@code adr-renewal-uplift-basis-and-precedence.md} D-01, D-02, D-04, D-05 &amp; {@code DEC-006 OD-W03-2}).
 *
 * <p>Supports full 5-rung per-field precedence via {@link #resolveFiveRung}:
 * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES} where {@code RULES} may supply uplift percentage
 * ONLY (never a missing {@code mode}, basis, cap, floor, or price-as-of date). Missing mode fails closed
 * with HTTP 422 {@code UNRESOLVED_RENEWAL_MODE}; missing percentage for {@code UPLIFT_PCT} fails closed
 * with HTTP 422 {@code UNRESOLVED_UPLIFT}; contradictory bounds or out-of-bounds overrides fail closed
 * with HTTP 422 {@code PRICE_PROTECTION_CONFLICT}.
 *
 * <p>Preserves all legacy 3-rung signatures ({@link #calculateForArr}, {@link #calculateForUnit},
 * {@link #selectEffectivePolicy}) for backward compatibility with existing callers.
 */
@Component
public class RenewalUpliftCalculator {

    public static final String MODE_SAME = "SAME";
    public static final String MODE_UPLIFT_PCT = "UPLIFT_PCT";
    public static final String MODE_START_FROM_SCRATCH = "START_FROM_SCRATCH";

    public static final String BASIS_CONTRACTED_NET = "CONTRACTED_NET";
    public static final String BASIS_EXIT_NET = "EXIT_NET";
    public static final String BASIS_CURRENT_LIST = "CURRENT_LIST";
    public static final String PRICE_AS_OF_EFFECTIVE_DATE = "EFFECTIVE_DATE";

    public static final String PRECEDENCE_CLAUSE = "CLAUSE";
    public static final String PRECEDENCE_LINE = "LINE";
    public static final String PRECEDENCE_AGREEMENT = "AGREEMENT";
    public static final String PRECEDENCE_ACCOUNT = "ACCOUNT";
    public static final String PRECEDENCE_RULES = "RULES";
    public static final String PRECEDENCE_DEFAULT = "DEFAULT";

    private static final int UNIT_SCALE = 4;
    private static final int AMOUNT_SCALE = 2;
    private static final BigDecimal ZERO_PCT = new BigDecimal("0.0000");

    /**
     * Selects the highest-version {@code ACTIVE} policy effective on {@code effectiveOn}.
     */
    public Optional<RenewalPolicyRecord> selectEffectivePolicy(List<RenewalPolicyRecord> policies, LocalDate effectiveOn) {
        if (policies == null || policies.isEmpty()) {
            return Optional.empty();
        }
        return policies.stream()
                .filter(Objects::nonNull)
                .filter(row -> isEffective(row, effectiveOn))
                .max(Comparator.comparingInt(row -> row.getPolicyVersion() == null ? 0 : row.getPolicyVersion()));
    }

    /**
     * Computes renewal uplift directly against an aggregate exit-period ARR basis ({@code ContractedNet}).
     * Preserves legacy 3-rung signature and {@code OD-W03-2} default-to-{@code SAME} behavior when all
     * three policy records are {@code null}.
     */
    public RenewalUpliftDecision calculateForArr(
            BigDecimal priorArr,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
        BigDecimal safePrior = priorArr == null ? BigDecimal.ZERO : priorArr;
        return calculateForUnit(safePrior, BigDecimal.ONE, 1, linePolicy, agreementPolicy, accountPolicy);
    }

    /**
     * Computes renewal uplift on a unit-price exit basis ({@code exitNetUnit}) scaled by
     * {@code quantity * billingPeriodsPerYear} into scale-2 {@code priorArr} and {@code upliftedArr}.
     * Preserves legacy 3-rung signature while returning full per-field winning sources.
     */
    public RenewalUpliftDecision calculateForUnit(
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
        validateUnitInputs(exitNetUnit, quantity, billingPeriodsPerYear);

        BigDecimal multiplier = quantity.multiply(BigDecimal.valueOf(billingPeriodsPerYear));
        BigDecimal priorArr = exitNetUnit.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal exitUnitScale4 = exitNetUnit.setScale(UNIT_SCALE, RoundingMode.HALF_UP);

        // Legacy OD-W03-2 Option A: when all three legacy policy records are null, default to SAME 0.0000%.
        if (linePolicy == null && agreementPolicy == null && accountPolicy == null) {
            return new RenewalUpliftDecision(
                    priorArr,
                    priorArr,
                    exitUnitScale4,
                    MODE_SAME,
                    ZERO_PCT,
                    BASIS_CONTRACTED_NET,
                    PRECEDENCE_DEFAULT,
                    false,
                    false,
                    null,
                    null,
                    PRICE_AS_OF_EFFECTIVE_DATE,
                    PRECEDENCE_DEFAULT,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false);
        }

        return resolveFiveRung(
                exitNetUnit,
                quantity,
                billingPeriodsPerYear,
                null,
                null,
                RenewalPolicyRung.fromRecord(PRECEDENCE_LINE, linePolicy),
                RenewalPolicyRung.fromRecord(PRECEDENCE_AGREEMENT, agreementPolicy),
                RenewalPolicyRung.fromRecord(PRECEDENCE_ACCOUNT, accountPolicy),
                null,
                false);
    }

    /**
     * Convenience overload for {@link #resolveFiveRung} with {@code upliftAlreadyApplied = false}.
     */
    public RenewalUpliftDecision resolveFiveRung(
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            LocalDate effectiveOn,
            RenewalPolicyRung clauseRung,
            RenewalPolicyRung lineRung,
            RenewalPolicyRung agreementRung,
            RenewalPolicyRung accountRung,
            RenewalPolicyRung rulesRung) {
        return resolveFiveRung(
                exitNetUnit,
                quantity,
                billingPeriodsPerYear,
                effectiveOn,
                clauseRung,
                lineRung,
                agreementRung,
                accountRung,
                rulesRung,
                false);
    }

    /**
     * Full Accepted ADR D-04 5-rung per-field precedence resolver:
     * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES}.
     *
     * <ul>
     *   <li>{@code RULES} may supply {@code upliftPercentPoints} ONLY — never {@code mode}, {@code basis},
     *       {@code priceAsOf}, caps, floors, overrides, or price locks.</li>
     *   <li>When no non-RULES rung supplies {@code mode}, fails closed with HTTP 422 {@code UNRESOLVED_RENEWAL_MODE}
     *       (no silent {@code SAME} fallback).</li>
     *   <li>{@code START_FROM_SCRATCH} stays strictly distinct ({@code startFromScratch = true},
     *       {@code resolvedUnitPrice = null}) from contract-term-inheriting renewals.</li>
     *   <li>Price lock ending on date D holds price fixed for {@code effectiveOn <= D} and allows change on
     *       {@code D + 1}; {@code upliftAlreadyApplied = true} prevents double-uplift on re-evaluation (T06).</li>
     * </ul>
     */
    public RenewalUpliftDecision resolveFiveRung(
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            LocalDate effectiveOn,
            RenewalPolicyRung clauseRung,
            RenewalPolicyRung lineRung,
            RenewalPolicyRung agreementRung,
            RenewalPolicyRung accountRung,
            RenewalPolicyRung rulesRung,
            boolean upliftAlreadyApplied) {
        validateUnitInputs(exitNetUnit, quantity, billingPeriodsPerYear);

        BigDecimal multiplier = quantity.multiply(BigDecimal.valueOf(billingPeriodsPerYear));
        BigDecimal priorArr = exitNetUnit.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal exitUnitScale4 = exitNetUnit.setScale(UNIT_SCALE, RoundingMode.HALF_UP);

        List<RenewalPolicyRung> policyRungs = effectiveRungs(
                effectiveOn, clauseRung, lineRung, agreementRung, accountRung);
        List<RenewalPolicyRung> allRungs = new ArrayList<>(policyRungs);
        if (rulesRung != null && rulesRung.isEffectiveOn(effectiveOn)) {
            allRungs.add(rulesRung);
        }

        // ADR D-04: mode is resolved strictly from CLAUSE > LINE > AGREEMENT > ACCOUNT (RULES never supplies mode).
        FieldWin<String> modeWin = firstNonBlank(policyRungs, renewalPolicyRung -> renewalPolicyRung.mode());
        if (modeWin == null) {
            throw new BusinessException(
                    "Renewal mode is unresolved across CLAUSE, LINE, AGREEMENT, and ACCOUNT rungs",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_RENEWAL_MODE");
        }
        String mode = modeWin.value().trim().toUpperCase(Locale.ROOT);
        String modeSource = modeWin.level();
        UUID primaryPolicyId = modeWin.rung().sourceId();
        Integer primaryPolicyVersion = modeWin.rung().policyVersion();

        // Keep genuine START_FROM_SCRATCH renewals (DRG-593 / DRG-1016) strictly distinct from term-inheriting renewals.
        if (MODE_START_FROM_SCRATCH.equals(mode)) {
            FieldWin<String> basisWin = firstNonBlank(policyRungs, renewalPolicyRung -> renewalPolicyRung.basis());
            FieldWin<String> priceAsOfWin = firstNonBlank(policyRungs, renewalPolicyRung -> renewalPolicyRung.priceAsOf());
            String scratchBasis = basisWin != null ? basisWin.value().trim().toUpperCase(Locale.ROOT) : BASIS_CURRENT_LIST;
            String priceAsOf = priceAsOfWin != null
                    ? priceAsOfWin.value().trim().toUpperCase(Locale.ROOT)
                    : PRICE_AS_OF_EFFECTIVE_DATE;
            return new RenewalUpliftDecision(
                    priorArr,
                    priorArr,
                    null,
                    MODE_START_FROM_SCRATCH,
                    ZERO_PCT,
                    scratchBasis,
                    modeSource,
                    false,
                    false,
                    primaryPolicyId,
                    primaryPolicyVersion,
                    priceAsOf,
                    modeSource,
                    null,
                    null,
                    null,
                    null,
                    null,
                    true);
        }

        if (!MODE_SAME.equals(mode) && !MODE_UPLIFT_PCT.equals(mode)) {
            throw new BusinessException("Unsupported renewal uplift mode: " + mode,
                    HttpStatus.UNPROCESSABLE_CONTENT, "MODE_OUT_OF_SLICE");
        }

        FieldWin<String> basisWin = firstNonBlank(policyRungs, renewalPolicyRung -> renewalPolicyRung.basis());
        String resolvedBasis = basisWin != null
                ? normalizeBasis(basisWin.value())
                : BASIS_CONTRACTED_NET;

        FieldWin<String> priceAsOfWin = firstNonBlank(policyRungs, rung -> rung.priceAsOf());
        String resolvedPriceAsOf = priceAsOfWin != null
                ? priceAsOfWin.value().trim().toUpperCase(Locale.ROOT)
                : PRICE_AS_OF_EFFECTIVE_DATE;

        // Protection bounds resolved strictly from CLAUSE > LINE > AGREEMENT > ACCOUNT (never RULES).
        FieldWin<BigDecimal> maxIncreaseWin = firstNonNull(policyRungs, rung -> rung.maxIncreasePct());
        FieldWin<BigDecimal> minIncreaseWin = firstNonNull(policyRungs, rung -> rung.minIncreasePct());
        FieldWin<BigDecimal> minUnitWin = firstNonNull(policyRungs, rung -> rung.minUnitAmount());
        FieldWin<Boolean> notBelowExitNetWin = firstNonNull(policyRungs, rung -> rung.notBelowExitNet());
        boolean notBelowExitNet = notBelowExitNetWin == null || Boolean.TRUE.equals(notBelowExitNetWin.value());

        // D-02 step 2: directionally normalize caps (FLOOR) and floors (CEILING) at scale 4.
        BigDecimal normalizedCap = maxIncreaseWin == null
                ? null
                : exitNetUnit.multiply(percentFactor(maxIncreaseWin.value())).setScale(UNIT_SCALE, RoundingMode.FLOOR);
        String capSource = maxIncreaseWin == null ? null : maxIncreaseWin.level();

        BigDecimal normalizedFloor = null;
        String floorSource = null;
        if (notBelowExitNet) {
            normalizedFloor = exitNetUnit.setScale(UNIT_SCALE, RoundingMode.CEILING);
            floorSource = notBelowExitNetWin != null ? notBelowExitNetWin.level() : PRECEDENCE_DEFAULT;
        }
        if (minIncreaseWin != null) {
            BigDecimal pctFloor = exitNetUnit.multiply(percentFactor(minIncreaseWin.value()))
                    .setScale(UNIT_SCALE, RoundingMode.CEILING);
            if (normalizedFloor == null || pctFloor.compareTo(normalizedFloor) > 0) {
                normalizedFloor = pctFloor;
                floorSource = minIncreaseWin.level();
            }
        }
        if (minUnitWin != null) {
            BigDecimal absFloor = minUnitWin.value().setScale(UNIT_SCALE, RoundingMode.CEILING);
            if (normalizedFloor == null || absFloor.compareTo(normalizedFloor) > 0) {
                normalizedFloor = absFloor;
                floorSource = minUnitWin.level();
            }
        }

        // D-02 step 3: contradictory bounds fail closed before selecting any price, for every mode.
        if (normalizedCap != null && normalizedFloor != null && normalizedFloor.compareTo(normalizedCap) > 0) {
            throw new BusinessException(
                    "Renewal price protection conflict: normalized floor " + normalizedFloor
                            + " exceeds normalized cap " + normalizedCap,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "PRICE_PROTECTION_CONFLICT");
        }

        // T05: explicit override outside protection bounds fails closed with PRICE_PROTECTION_CONFLICT.
        FieldWin<BigDecimal> overrideWin = firstNonNull(policyRungs, rung -> rung.overrideUnitAmount());
        if (overrideWin != null) {
            BigDecimal overrideUnit = overrideWin.value().setScale(UNIT_SCALE, RoundingMode.HALF_UP);
            if ((normalizedCap != null && overrideUnit.compareTo(normalizedCap) > 0)
                    || (normalizedFloor != null && overrideUnit.compareTo(normalizedFloor) < 0)) {
                throw new BusinessException(
                        "Renewal override unit " + overrideUnit + " violates price protection bounds ["
                                + normalizedFloor + ", " + normalizedCap + "]",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "PRICE_PROTECTION_CONFLICT");
            }
        }

        // T06: inclusive price lock until date D holds price fixed while effectiveOn <= D; allows change on D + 1.
        FieldWin<LocalDate> lockWin = firstNonNull(policyRungs, rung -> rung.priceLockUntil());
        boolean priceLocked = lockWin != null && effectiveOn != null && !effectiveOn.isAfter(lockWin.value());

        // T06: idempotency guard ensures first renewal uplift is applied exactly once (never double-uplifted).
        if (priceLocked || upliftAlreadyApplied) {
            return new RenewalUpliftDecision(
                    priorArr,
                    priorArr,
                    exitUnitScale4,
                    mode,
                    ZERO_PCT,
                    resolvedBasis,
                    modeSource,
                    false,
                    false,
                    primaryPolicyId,
                    primaryPolicyVersion,
                    resolvedPriceAsOf,
                    modeSource,
                    null,
                    capSource,
                    floorSource,
                    normalizedCap,
                    normalizedFloor,
                    false);
        }

        BigDecimal resolvedUnit;
        BigDecimal appliedPercentPoints;
        String upliftPctSource = null;
        boolean capApplied = false;
        boolean floorApplied = false;

        if (overrideWin != null) {
            resolvedUnit = overrideWin.value().setScale(UNIT_SCALE, RoundingMode.HALF_UP);
            appliedPercentPoints = exitNetUnit.signum() > 0
                    ? resolvedUnit.subtract(exitNetUnit)
                            .multiply(BigDecimal.valueOf(100))
                            .divide(exitNetUnit, UNIT_SCALE, RoundingMode.HALF_UP)
                    : ZERO_PCT;
            upliftPctSource = overrideWin.level();
        } else if (MODE_SAME.equals(mode)) {
            resolvedUnit = exitUnitScale4;
            if ((normalizedCap != null && resolvedUnit.compareTo(normalizedCap) > 0)
                    || (normalizedFloor != null && resolvedUnit.compareTo(normalizedFloor) < 0)) {
                throw new BusinessException(
                        "Renewal mode SAME violates price protection bounds [" + normalizedFloor + ", " + normalizedCap + "]",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "PRICE_PROTECTION_CONFLICT");
            }
            appliedPercentPoints = ZERO_PCT;
        } else {
            // UPLIFT_PCT: percentage may come from CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES.
            FieldWin<BigDecimal> pctWin = firstNonNull(allRungs, rung -> rung.upliftPercentPoints());
            if (pctWin == null) {
                throw new BusinessException(
                        "Renewal uplift percent is missing for UPLIFT_PCT mode",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "UNRESOLVED_UPLIFT");
            }
            upliftPctSource = pctWin.level();
            BigDecimal rawPct = pctWin.value();
            appliedPercentPoints = rawPct.setScale(UNIT_SCALE, RoundingMode.HALF_UP);

            // D-01 & D-05: compute exact candidate, round HALF_UP to scale 4, then clamp to normalized bounds.
            BigDecimal candidate = exitNetUnit.multiply(percentFactor(rawPct))
                    .setScale(UNIT_SCALE, RoundingMode.HALF_UP);
            if (normalizedCap != null && candidate.compareTo(normalizedCap) > 0) {
                candidate = normalizedCap;
                capApplied = true;
            }
            if (normalizedFloor != null && candidate.compareTo(normalizedFloor) < 0) {
                candidate = normalizedFloor;
                floorApplied = true;
            }
            resolvedUnit = candidate;
        }

        BigDecimal upliftedArr = resolvedUnit.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);

        return new RenewalUpliftDecision(
                priorArr,
                upliftedArr,
                resolvedUnit,
                mode,
                appliedPercentPoints,
                resolvedBasis,
                modeSource,
                capApplied,
                floorApplied,
                primaryPolicyId,
                primaryPolicyVersion,
                resolvedPriceAsOf,
                modeSource,
                upliftPctSource,
                capSource,
                floorSource,
                normalizedCap,
                normalizedFloor,
                false);
    }

    private static void validateUnitInputs(BigDecimal exitNetUnit, BigDecimal quantity, int billingPeriodsPerYear) {
        if (exitNetUnit == null || exitNetUnit.signum() < 0) {
            throw new BusinessException("Exit net amount must be non-negative", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        if (quantity == null || quantity.signum() < 0 || billingPeriodsPerYear < 1) {
            throw new BusinessException("Quantity and billing periods must be positive", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
    }

    private static String normalizeBasis(String rawBasis) {
        String normalized = rawBasis.trim().toUpperCase(Locale.ROOT);
        return BASIS_EXIT_NET.equals(normalized) ? BASIS_CONTRACTED_NET : normalized;
    }

    private static BigDecimal percentFactor(BigDecimal percentPoints) {
        return BigDecimal.ONE.add(percentPoints.movePointLeft(2));
    }

    private static boolean isEffective(RenewalPolicyRecord row, LocalDate on) {
        if (!RenewalPolicyRecord.STATUS_ACTIVE.equals(row.getStatus())) {
            return false;
        }
        if (on == null) {
            return true;
        }
        if (row.getEffectiveFrom() != null && on.isBefore(row.getEffectiveFrom())) {
            return false;
        }
        return row.getEffectiveTo() == null || !on.isAfter(row.getEffectiveTo());
    }

    private static List<RenewalPolicyRung> effectiveRungs(LocalDate effectiveOn, RenewalPolicyRung... candidates) {
        List<RenewalPolicyRung> result = new ArrayList<>(candidates.length);
        for (RenewalPolicyRung candidate : candidates) {
            if (candidate != null && candidate.isEffectiveOn(effectiveOn)) {
                result.add(candidate);
            }
        }
        return result;
    }

    private static FieldWin<String> firstNonBlank(
            List<RenewalPolicyRung> rungs,
            Function<RenewalPolicyRung, String> getter) {
        for (RenewalPolicyRung rung : rungs) {
            String value = getter.apply(rung);
            if (value != null && !value.isBlank()) {
                return new FieldWin<>(value, rung.level(), rung);
            }
        }
        return null;
    }

    private static <T> FieldWin<T> firstNonNull(
            List<RenewalPolicyRung> rungs,
            Function<RenewalPolicyRung, T> getter) {
        for (RenewalPolicyRung rung : rungs) {
            T value = getter.apply(rung);
            if (value != null) {
                return new FieldWin<>(value, rung.level(), rung);
            }
        }
        return null;
    }

    private record FieldWin<T>(T value, String level, RenewalPolicyRung rung) {
    }
}
