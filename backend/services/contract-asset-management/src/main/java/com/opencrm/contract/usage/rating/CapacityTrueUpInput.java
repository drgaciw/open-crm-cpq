package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Pure input to {@link CapacityTrueUpPolicyCalculator#evaluate(CapacityTrueUpInput)}. */
public record CapacityTrueUpInput(
        UUID tenantId,
        String subscriptionId,
        String contractId,
        String metricCode,
        String currencyCode,
        BigDecimal contractedEntitlement,
        LocalDate assessmentDate,
        List<UsageObservation> observations,
        List<TrueUpPolicyRule> candidatePolicies,
        boolean snapshotFrozen) {
}
