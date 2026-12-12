package com.opencrm.approval.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code EvaluateQuote(quoteVersion)} against the commercial policies defined by DRG-441.
 *
 * <p>Discount over the maximum, term over the maximum, and a restricted clause require approval.
 * A margin below the floor is blocked: the floor is a value the deal must retain, not an escalation band.
 * A threshold whose actual value was not measured is blocked, so an absent fact cannot pass.
 * No applicable policy is a pass. Deprecated, deleted, out-of-window, and out-of-scope policies are ignored.
 * This does not choose an approver or write an approval request.
 */
public final class QuotePolicyEvaluator {

    private QuotePolicyEvaluator() {
    }

    public static QuotePolicyDecision evaluateQuote(QuoteVersionFacts quoteVersion, List<CommercialPolicy> policies) {
        return evaluateQuote(quoteVersion, policies, List.of(), null);
    }

    /**
     * DRG-445 (A2.2): additive evaluation returning expired exceptions alongside the fresh decision
     * so callers can fail closed on stale authorizations while retaining expired exception evidence.
     */
    public record EvaluationWithEvidence(
            QuotePolicyDecision decision,
            List<PolicyExceptionGrant> expiredExceptions) {
        public EvaluationWithEvidence {
            expiredExceptions = expiredExceptions == null ? List.of() : List.copyOf(expiredExceptions);
        }
    }

    public static EvaluationWithEvidence evaluateQuoteWithEvidence(
            QuoteVersionFacts quoteVersion,
            List<CommercialPolicy> policies,
            List<PolicyExceptionGrant> exceptions,
            Instant now) {
        QuotePolicyDecision decision = evaluateQuote(quoteVersion, policies, exceptions, now);
        List<PolicyExceptionGrant> expired = (exceptions == null || now == null)
                ? List.of()
                : exceptions.stream()
                        .filter(grant -> grant != null && (grant.expiresAt() == null || !grant.expiresAt().isAfter(now)))
                        .toList();
        return new EvaluationWithEvidence(decision, expired);
    }

    /**
     * Same verdict as {@link #evaluateQuote(QuoteVersionFacts, List)}, after an active exception for this
     * quote version and policy has satisfied the breaches it covers. An expired grant, or a grant for another
     * quote version or policy, leaves the breach in place.
     */
    public static QuotePolicyDecision evaluateQuote(
            QuoteVersionFacts quoteVersion,
            List<CommercialPolicy> policies,
            List<PolicyExceptionGrant> exceptions,
            Instant now) {
        List<PolicyBreach> breaches = new ArrayList<>();
        List<PolicyBreach> waivedBreaches = new ArrayList<>();
        List<Long> applied = new ArrayList<>();
        List<CommercialPolicy> applicable = policies == null ? List.of() : policies;
        List<PeriodPolicyFacts> periods = quoteVersion == null ? List.of() : quoteVersion.periods();
        boolean perPeriod = !periods.isEmpty();
        for (CommercialPolicy policy : applicable) {
            if (!applies(policy, quoteVersion)) {
                continue;
            }
            if (policy.getId() != null) {
                applied.add(policy.getId());
            }
            List<PolicyThreshold> thresholds = policy.getThresholds() == null ? List.of() : policy.getThresholds();
            if (perPeriod) {
                for (PeriodPolicyFacts period : periods) {
                    if (period == null) {
                        continue;
                    }
                    for (PolicyThreshold threshold : thresholds) {
                        if (threshold == null || threshold.isDeleted() || threshold.getThresholdType() == null) {
                            continue;
                        }
                        PolicyBreach breach = breachForPeriod(policy, threshold, period);
                        if (breach != null) {
                            if (honored(quoteVersion, breach, exceptions, now)) {
                                waivedBreaches.add(breach);
                            } else {
                                breaches.add(breach);
                            }
                        }
                    }
                }
            } else {
                for (PolicyThreshold threshold : thresholds) {
                    if (threshold == null || threshold.isDeleted() || threshold.getThresholdType() == null) {
                        continue;
                    }
                    PolicyBreach breach = breach(policy, threshold, quoteVersion);
                    if (breach != null) {
                        if (honored(quoteVersion, breach, exceptions, now)) {
                            waivedBreaches.add(breach);
                        } else {
                            breaches.add(breach);
                        }
                    }
                }
            }
        }
        if (perPeriod) {
            for (PeriodPolicyFacts period : periods) {
                if (period == null) {
                    continue;
                }
                if (period.absoluteFloorPrice() != null
                        && period.netUnitPrice() != null
                        && period.netUnitPrice().compareTo(period.absoluteFloorPrice()) < 0) {
                    breaches.add(new PolicyBreach(
                            null,
                            null,
                            ThresholdType.MARGIN_FLOOR,
                            plain(period.netUnitPrice()),
                            plain(period.absoluteFloorPrice()),
                            BreachEffect.BLOCKED,
                            "ABSOLUTE_FLOOR_BREACHED",
                            period.periodId()));
                }
            }
        }
        return new QuotePolicyDecision(verdict(breaches), breaches, applied, waivedBreaches);
    }

/**
     * An exception covers a breach only when it names this quote, this quote version, this policy and the
     * evaluation tenant, and its expiry is still strictly in the future. A missing evaluation tenant does not
     * block a grant: quotes recorded before a tenant claim have none.
     */
    private static boolean honored(
            QuoteVersionFacts quoteVersion,
            PolicyBreach breach,
            List<PolicyExceptionGrant> exceptions,
            Instant now) {
        if (quoteVersion == null || breach == null || breach.policyId() == null || exceptions == null || now == null
                || quoteVersion.quoteId() == null || quoteVersion.quoteVersion() == null) {
            return false;
        }
        for (PolicyExceptionGrant grant : exceptions) {
            if (grant == null || grant.expiresAt() == null || grant.quoteId() == null) {
                continue;
            }
            if (!grant.quoteId().equals(quoteVersion.quoteId()) || grant.quoteVersion() != quoteVersion.quoteVersion()) {
                continue;
            }
            if (grant.policyId() != breach.policyId()) {
                continue;
            }
            if (!sameTenant(quoteVersion.tenantId(), grant.tenantId())) {
                continue;
            }
            if (grant.expiresAt().isAfter(now)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameTenant(String evaluationTenant, String grantTenant) {
        if (evaluationTenant == null || evaluationTenant.isBlank()) {
            return true;
        }
        return grantTenant != null && evaluationTenant.strip().equals(grantTenant.strip());
    }

    private static PolicyVerdict verdict(List<PolicyBreach> breaches) {
        PolicyVerdict verdict = PolicyVerdict.PASS;
        for (PolicyBreach breach : breaches) {
            if (breach.effect() == BreachEffect.BLOCKED) {
                return PolicyVerdict.BLOCKED;
            }
            verdict = PolicyVerdict.REQUIRES_APPROVAL;
        }
        return verdict;
    }

    private static boolean applies(CommercialPolicy policy, QuoteVersionFacts facts) {
        if (policy == null || policy.isDeleted() || policy.getStatus() != PolicyStatus.ACTIVE) {
            return false;
        }
        if (!inForce(policy, facts.asOf())) {
            return false;
        }
        return matches(policy.getSegment(), facts.segment())
                && matches(policy.getProductFamily(), facts.productFamily())
                && matches(policy.getRegion(), facts.region());
    }

    /** A null or blank policy dimension applies to every quote. A null quote dimension matches every policy. */
    private static boolean matches(String policyValue, String quoteValue) {
        if (policyValue == null || policyValue.isBlank()) {
            return true;
        }
        if (quoteValue == null || quoteValue.isBlank()) {
            return true;
        }
        return policyValue.trim().equalsIgnoreCase(quoteValue.trim());
    }

    private static boolean inForce(CommercialPolicy policy, LocalDate asOf) {
        LocalDate start = policy.getEffectiveDate();
        LocalDate end = policy.getExpirationDate();
        if (asOf == null) {
            return start == null && end == null;
        }
        if (start != null && asOf.isBefore(start)) {
            return false;
        }
        return end == null || !asOf.isAfter(end);
    }

    private static PolicyBreach breach(CommercialPolicy policy, PolicyThreshold threshold, QuoteVersionFacts facts) {
        return evaluateThreshold(
                policy,
                threshold,
                facts.discountPercent(),
                facts.termMonths(),
                facts.marginPercent(),
                facts.clauseCodes(),
                null);
    }

    private static PolicyBreach breachForPeriod(CommercialPolicy policy, PolicyThreshold threshold, PeriodPolicyFacts period) {
        return evaluateThreshold(
                policy,
                threshold,
                period.discountPercent(),
                period.termMonths(),
                period.marginPercent(),
                period.clauseCodes(),
                period.periodId());
    }

    private static PolicyBreach evaluateThreshold(
            CommercialPolicy policy,
            PolicyThreshold threshold,
            BigDecimal discountPercent,
            Integer termMonths,
            BigDecimal marginPercent,
            List<String> clauseCodes,
            String periodId) {
        ThresholdType type = threshold.getThresholdType();
        return switch (type) {
            case DISCOUNT_PERCENT -> numeric(
                    policy, threshold, discountPercent, true, BreachEffect.REQUIRES_APPROVAL, periodId);
            case TERM_MONTHS -> numeric(
                    policy,
                    threshold,
                    termMonths == null ? null : BigDecimal.valueOf(termMonths),
                    true,
                    BreachEffect.REQUIRES_APPROVAL,
                    periodId);
            case MARGIN_FLOOR -> numeric(
                    policy, threshold, marginPercent, false, BreachEffect.BLOCKED, periodId);
            case NON_STANDARD_CLAUSE -> clause(policy, threshold, clauseCodes, periodId);
        };
    }

    /**
     * @param overLimit true when the threshold is a maximum (discount, term); false when it is a minimum (margin)
     */
    private static PolicyBreach numeric(
            CommercialPolicy policy,
            PolicyThreshold threshold,
            BigDecimal actual,
            boolean overLimit,
            BreachEffect whenBreached,
            String periodId) {
        BigDecimal limit = threshold.getLimitValue();
        if (actual == null || limit == null) {
            String code = actual == null ? unknownCode(threshold.getThresholdType()) : "THRESHOLD_LIMIT_UNKNOWN";
            return breach(policy, threshold, actual == null ? "unmeasured" : plain(actual),
                    limit == null ? "unmeasured" : plain(limit), BreachEffect.BLOCKED, code, periodId);
        }
        boolean breached = overLimit ? actual.compareTo(limit) > 0 : actual.compareTo(limit) < 0;
        if (!breached) {
            return null;
        }
        String code = whenBreached == BreachEffect.BLOCKED ? blockCode(threshold.getThresholdType()) : null;
        return breach(policy, threshold, plain(actual), plain(limit), whenBreached, code, periodId);
    }

    private static PolicyBreach clause(
            CommercialPolicy policy,
            PolicyThreshold threshold,
            List<String> clauseCodes,
            String periodId) {
        String restricted = threshold.getClauseCode();
        if (restricted == null || restricted.isBlank()) {
            return breach(policy, threshold, "unmeasured", "unmeasured", BreachEffect.BLOCKED, "CLAUSE_UNKNOWN", periodId);
        }
        String present = null;
        for (String code : clauseCodes == null ? List.<String>of() : clauseCodes) {
            if (code != null && code.trim().equalsIgnoreCase(restricted.trim())) {
                present = code.trim();
                break;
            }
        }
        if (present == null) {
            return null;
        }
        return breach(policy, threshold, present, restricted.trim(), BreachEffect.REQUIRES_APPROVAL, null, periodId);
    }

    /** A missing measurement. Margin uses the owner-confirmed code {@code MARGIN_UNKNOWN}. */
    private static String unknownCode(ThresholdType type) {
        return switch (type) {
            case MARGIN_FLOOR -> "MARGIN_UNKNOWN";
            case DISCOUNT_PERCENT -> "DISCOUNT_UNKNOWN";
            case TERM_MONTHS -> "TERM_UNKNOWN";
            case NON_STANDARD_CLAUSE -> "CLAUSE_UNKNOWN";
        };
    }

    /** A measured value that fails a hard stop. */
    private static String blockCode(ThresholdType type) {
        return switch (type) {
            case MARGIN_FLOOR -> "MARGIN_BELOW_FLOOR";
            case DISCOUNT_PERCENT -> "DISCOUNT_PERCENT";
            case TERM_MONTHS -> "TERM_MONTHS";
            case NON_STANDARD_CLAUSE -> "NON_STANDARD_CLAUSE";
        };
    }

    private static PolicyBreach breach(
            CommercialPolicy policy,
            PolicyThreshold threshold,
            String actual,
            String limit,
            BreachEffect effect,
            String reasonCode,
            String periodId) {
        return new PolicyBreach(
                policy.getId(),
                policy.getPolicyVersion(),
                threshold.getThresholdType(),
                actual,
                limit,
                effect,
                reasonCode,
                periodId);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
