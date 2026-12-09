package com.opencrm.approval.amendment;

import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.ThresholdType;

import java.math.BigDecimal;
import java.util.List;

/**
 * Finance ARR-delta amount stored on an existing policy row.
 *
 * <p>{@code V1_10} only allows four threshold types. The amount is a
 * {@link ThresholdType#NON_STANDARD_CLAUSE} whose clause code is {@link #CLAUSE_CODE} and whose
 * {@code limit_value} is the non-negative amount. Quote evaluation ignores that clause unless a
 * quote lists the same code, so this does not add a quote-approval breach. No migration.</p>
 */
final class Oq17PolicyThreshold {

    static final String CLAUSE_CODE = "OQ17_FINANCE_ARR_DELTA";

    private Oq17PolicyThreshold() {
    }

    /** The strictest (smallest) non-negative amount. Null when Finance has not stored one. */
    static BigDecimal minimumNonNegative(List<CommercialPolicy> policies) {
        BigDecimal minimum = null;
        if (policies == null) {
            return null;
        }
        for (CommercialPolicy policy : policies) {
            if (policy == null || policy.isDeleted() || policy.getStatus() != PolicyStatus.ACTIVE) {
                continue;
            }
            if (policy.getThresholds() == null) {
                continue;
            }
            for (PolicyThreshold threshold : policy.getThresholds()) {
                if (!isFinanceAmount(threshold)) {
                    continue;
                }
                BigDecimal limit = threshold.getLimitValue();
                if (minimum == null || limit.compareTo(minimum) < 0) {
                    minimum = limit;
                }
            }
        }
        return minimum;
    }

    private static boolean isFinanceAmount(PolicyThreshold threshold) {
        if (threshold == null || threshold.isDeleted() || threshold.getThresholdType() != ThresholdType.NON_STANDARD_CLAUSE) {
            return false;
        }
        String code = threshold.getClauseCode();
        if (code == null || !CLAUSE_CODE.equalsIgnoreCase(code.trim())) {
            return false;
        }
        return threshold.getLimitValue() != null && threshold.getLimitValue().signum() >= 0;
    }
}
