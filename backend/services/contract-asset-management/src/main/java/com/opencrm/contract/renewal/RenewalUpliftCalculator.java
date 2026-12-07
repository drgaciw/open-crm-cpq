package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure deterministic BC-09 renewal uplift calculator (DRG-462 / Accepted
 * {@code adr-renewal-uplift-basis-and-precedence.md} D-01, D-02, D-04, D-05 &amp; {@code DEC-006 OD-W03-2}).
 *
 * <p>Precedence is {@code LINE -> AGREEMENT -> ACCOUNT -> DEFAULT}. When no active {@link RenewalPolicyRecord}
 * applies, defaults to {@code mode = SAME}, {@code upliftPercentPoints = 0.0000}, {@code upliftBasis = CONTRACTED_NET},
 * {@code upliftPrecedenceLevel = DEFAULT}, {@code upliftedArr = priorArr} (scale 2 HALF_UP).
 *
 * <p>Caps are normalized down to scale 4 ({@link RoundingMode#FLOOR}) and floors are normalized up to scale 4
 * ({@link RoundingMode#CEILING}) so no post-clamp rounding can move the resolved unit outside its constraints.
 * Contradictory bounds fail closed with HTTP 422 {@code PRICE_PROTECTION_CONFLICT}.
 */
@Component
public class RenewalUpliftCalculator {

    public static final String MODE_SAME = "SAME";
    public static final String MODE_UPLIFT_PCT = "UPLIFT_PCT";
    public static final String BASIS_CONTRACTED_NET = "CONTRACTED_NET";

    public static final String PRECEDENCE_LINE = "LINE";
    public static final String PRECEDENCE_AGREEMENT = "AGREEMENT";
    public static final String PRECEDENCE_ACCOUNT = "ACCOUNT";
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
     */
    public RenewalUpliftDecision calculateForUnit(
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
        if (exitNetUnit == null || exitNetUnit.signum() < 0) {
            throw new BusinessException("Exit net amount must be non-negative", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        if (quantity == null || quantity.signum() < 0 || billingPeriodsPerYear < 1) {
            throw new BusinessException("Quantity and billing periods must be positive", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }

        BigDecimal multiplier = quantity.multiply(BigDecimal.valueOf(billingPeriodsPerYear));
        BigDecimal priorArr = exitNetUnit.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        BigDecimal exitUnitScale4 = exitNetUnit.setScale(UNIT_SCALE, RoundingMode.HALF_UP);

        // OD-W03-2 Option A: when no RenewalPolicyRecord exists at LINE, AGREEMENT, or ACCOUNT, default to SAME 0.0000%.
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
                    null);
        }

        List<Rung> rungs = nonNullRungs(linePolicy, agreementPolicy, accountPolicy);
        Rung primary = rungs.getFirst();
        String mode = primary.policy().getMode();
        if (!MODE_SAME.equals(mode) && !MODE_UPLIFT_PCT.equals(mode)) {
            throw new BusinessException("Unsupported renewal uplift mode: " + mode,
                    HttpStatus.UNPROCESSABLE_CONTENT, "MODE_OUT_OF_SLICE");
        }

        BigDecimal maxIncreasePct = firstNonNull(rungs, RenewalPolicyRecord::getMaxIncreasePct);
        BigDecimal minIncreasePct = firstNonNull(rungs, RenewalPolicyRecord::getMinIncreasePct);
        BigDecimal minUnitAmount = firstNonNull(rungs, RenewalPolicyRecord::getMinUnitAmount);
        Boolean notBelowExitNetFlag = firstNonNull(rungs, RenewalPolicyRecord::getNotBelowExitNet);
        boolean notBelowExitNet = notBelowExitNetFlag == null || notBelowExitNetFlag;

        // D-02 step 2: directionally normalize caps (FLOOR) and floors (CEILING) at scale 4.
        BigDecimal normalizedCap = maxIncreasePct == null
                ? null
                : exitNetUnit.multiply(percentFactor(maxIncreasePct)).setScale(UNIT_SCALE, RoundingMode.FLOOR);

        BigDecimal normalizedFloor = null;
        if (notBelowExitNet) {
            normalizedFloor = maxOf(normalizedFloor, exitNetUnit.setScale(UNIT_SCALE, RoundingMode.CEILING));
        }
        if (minIncreasePct != null) {
            BigDecimal pctFloor = exitNetUnit.multiply(percentFactor(minIncreasePct))
                    .setScale(UNIT_SCALE, RoundingMode.CEILING);
            normalizedFloor = maxOf(normalizedFloor, pctFloor);
        }
        if (minUnitAmount != null) {
            BigDecimal absFloor = minUnitAmount.setScale(UNIT_SCALE, RoundingMode.CEILING);
            normalizedFloor = maxOf(normalizedFloor, absFloor);
        }

        // D-02 step 3: contradictory bounds fail closed before selecting any price, for every mode.
        if (normalizedCap != null && normalizedFloor != null && normalizedFloor.compareTo(normalizedCap) > 0) {
            throw new BusinessException(
                    "Renewal price protection conflict: normalized floor " + normalizedFloor
                            + " exceeds normalized cap " + normalizedCap,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "PRICE_PROTECTION_CONFLICT");
        }

        BigDecimal resolvedUnit;
        BigDecimal appliedPercentPoints;
        boolean capApplied = false;
        boolean floorApplied = false;

        if (MODE_SAME.equals(mode)) {
            // D-02 step 5: SAME stays on stored scale-4 exit net; outside bounds is PRICE_PROTECTION_CONFLICT.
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
            BigDecimal rawPct = firstNonNull(rungs, RenewalPolicyRecord::getUpliftPercentPoints);
            if (rawPct == null) {
                throw new BusinessException(
                        "Renewal uplift percent is missing for UPLIFT_PCT mode",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "UNRESOLVED_UPLIFT");
            }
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
        UUID policyId = primary.policy().getId();
        Integer policyVersion = primary.policy().getPolicyVersion();

        return new RenewalUpliftDecision(
                priorArr,
                upliftedArr,
                resolvedUnit,
                mode,
                appliedPercentPoints,
                BASIS_CONTRACTED_NET,
                primary.precedenceLevel(),
                capApplied,
                floorApplied,
                policyId,
                policyVersion);
    }

    private static BigDecimal percentFactor(BigDecimal percentPoints) {
        return BigDecimal.ONE.add(percentPoints.movePointLeft(2));
    }

    private static BigDecimal maxOf(BigDecimal current, BigDecimal candidate) {
        if (current == null) {
            return candidate;
        }
        return candidate.compareTo(current) > 0 ? candidate : current;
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

    private static List<Rung> nonNullRungs(
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
        java.util.ArrayList<Rung> rungs = new java.util.ArrayList<>(3);
        if (linePolicy != null) {
            rungs.add(new Rung(PRECEDENCE_LINE, linePolicy));
        }
        if (agreementPolicy != null) {
            rungs.add(new Rung(PRECEDENCE_AGREEMENT, agreementPolicy));
        }
        if (accountPolicy != null) {
            rungs.add(new Rung(PRECEDENCE_ACCOUNT, accountPolicy));
        }
        return rungs;
    }

    private static <T> T firstNonNull(List<Rung> rungs, java.util.function.Function<RenewalPolicyRecord, T> getter) {
        for (Rung rung : rungs) {
            T value = getter.apply(rung.policy());
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private record Rung(String precedenceLevel, RenewalPolicyRecord policy) {
    }
}
