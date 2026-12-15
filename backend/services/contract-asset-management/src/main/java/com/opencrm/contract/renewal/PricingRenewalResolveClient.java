package com.opencrm.contract.renewal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Outbound client contract for delegating BC-09 5-rung renewal uplift resolution to
 * {@code pricing-service} {@code POST /internal/v1/pricing/renewals/resolve} (DRG-567 / L6-R03).
 */
public interface PricingRenewalResolveClient {

    /**
     * Resolves a renewal uplift decision by calling {@code POST /internal/v1/pricing/renewals/resolve}
     * with the ordered unmerged rungs and mapping the authoritative response into {@link RenewalUpliftDecision}.
     */
    default RenewalUpliftDecision resolve(
            String currency,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            int termMonths,
            LocalDate effectiveOn,
            List<RenewalPolicyRung> rungs,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit) {
        return resolve(currency, exitNetUnit, quantity, billingPeriodsPerYear, termMonths,
                effectiveOn, rungs, upliftAlreadyApplied, priorListUnit, null);
    }

    /**
     * Resolves a renewal uplift decision including optional {@code productExternalId} for as-of list bases.
     */
    RenewalUpliftDecision resolve(
            String currency,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            int termMonths,
            LocalDate effectiveOn,
            List<RenewalPolicyRung> rungs,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit,
            String productExternalId);
}
