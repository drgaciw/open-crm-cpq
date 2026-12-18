package com.opencrm.contract.usage.rating;

import java.util.List;

/** Immutable pinned rate schedule snapshot consumed by {@link UsagePeriodRateCalculator}. */
public record PinnedRateSchedule(
        String rateScheduleUuid,
        int rateScheduleVersion,
        String metricCode,
        String currencyCode,
        UsageTierModel tierModel,
        List<PinnedRateTier> tiers,
        String roundingPolicyVersion) {

    /** Backward-compatible 6-argument constructor defaulting {@code roundingPolicyVersion} to signed {@code v1}. */
    public PinnedRateSchedule(
            String rateScheduleUuid,
            int rateScheduleVersion,
            String metricCode,
            String currencyCode,
            UsageTierModel tierModel,
            List<PinnedRateTier> tiers) {
        this(rateScheduleUuid, rateScheduleVersion, metricCode, currencyCode, tierModel, tiers,
                UsagePeriodRateCalculator.DEFAULT_ROUNDING_POLICY_VERSION);
    }
}
