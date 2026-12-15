package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * BC-09 renewal uplift facade delegating strictly to {@code pricing-service}
 * {@code POST /internal/v1/pricing/renewals/resolve} via {@link PricingRenewalResolveClient}
 * (DRG-567 / DEC-048 L6-R03).
 *
 * <p>Zero silent local fallback and zero silent default-to-{@code SAME} on missing policies:
 * every resolution call invokes the authoritative pricing resolver so missing mode/rate,
 * protection conflicts, price locks, first-uplift-once markers, and {@code START_FROM_SCRATCH}
 * behave identically across CAM and {@code quote-service}.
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

    private static final String DEFAULT_CURRENCY = "USD";
    private static final int DEFAULT_TERM_MONTHS = 12;

    private final PricingRenewalResolveClient pricingClient;

    @Autowired
    public RenewalUpliftCalculator(PricingRenewalResolveClient pricingClient) {
        this.pricingClient = Objects.requireNonNull(pricingClient, "pricingClient is required");
    }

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

    public RenewalUpliftDecision calculateForArr(
            BigDecimal priorArr,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
        BigDecimal safePrior = priorArr == null ? BigDecimal.ZERO : priorArr;
        return calculateForUnit(safePrior, BigDecimal.ONE, 1, linePolicy, agreementPolicy, accountPolicy);
    }

    public RenewalUpliftDecision calculateForUnit(
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy) {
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
        return resolveFiveRungWithContext(
                DEFAULT_CURRENCY,
                DEFAULT_TERM_MONTHS,
                exitNetUnit,
                quantity,
                billingPeriodsPerYear,
                effectiveOn,
                clauseRung,
                lineRung,
                agreementRung,
                accountRung,
                rulesRung,
                upliftAlreadyApplied,
                null,
                null);
    }

    RenewalUpliftDecision resolveFiveRungWithContext(
            String currency,
            int termMonths,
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
        return resolveFiveRungWithContext(
                currency,
                termMonths,
                exitNetUnit,
                quantity,
                billingPeriodsPerYear,
                effectiveOn,
                clauseRung,
                lineRung,
                agreementRung,
                accountRung,
                rulesRung,
                upliftAlreadyApplied,
                null,
                null);
    }

    RenewalUpliftDecision resolveFiveRungWithContext(
            String currency,
            int termMonths,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            LocalDate effectiveOn,
            RenewalPolicyRung clauseRung,
            RenewalPolicyRung lineRung,
            RenewalPolicyRung agreementRung,
            RenewalPolicyRung accountRung,
            RenewalPolicyRung rulesRung,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit,
            String productExternalId) {
        validateUnitInputs(exitNetUnit, quantity, billingPeriodsPerYear);

        List<RenewalPolicyRung> orderedRungs = new ArrayList<>(5);
        if (clauseRung != null) {
            orderedRungs.add(clauseRung);
        }
        if (lineRung != null) {
            orderedRungs.add(lineRung);
        }
        if (agreementRung != null) {
            orderedRungs.add(agreementRung);
        }
        if (accountRung != null) {
            orderedRungs.add(accountRung);
        }
        if (rulesRung != null) {
            orderedRungs.add(rulesRung);
        }

        return pricingClient.resolve(
                currency,
                exitNetUnit,
                quantity,
                billingPeriodsPerYear,
                termMonths,
                effectiveOn,
                orderedRungs,
                upliftAlreadyApplied,
                priorListUnit,
                productExternalId);
    }

    private static void validateUnitInputs(BigDecimal exitNetUnit, BigDecimal quantity, int billingPeriodsPerYear) {
        if (exitNetUnit == null || exitNetUnit.signum() < 0) {
            throw new BusinessException(
                    "exitNetUnit must be non-null and non-negative",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
        if (quantity == null || quantity.signum() <= 0) {
            throw new BusinessException(
                    "quantity must be positive",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
        if (billingPeriodsPerYear < 1) {
            throw new BusinessException(
                    "billingPeriodsPerYear must be at least 1",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
    }

    private static boolean isEffective(RenewalPolicyRecord record, LocalDate effectiveOn) {
        if (!RenewalPolicyRecord.STATUS_ACTIVE.equalsIgnoreCase(record.getStatus())) {
            return false;
        }
        if (effectiveOn == null) {
            return true;
        }
        if (record.getEffectiveFrom() != null && effectiveOn.isBefore(record.getEffectiveFrom())) {
            return false;
        }
        return record.getEffectiveTo() == null || !effectiveOn.isAfter(record.getEffectiveTo());
    }
}
