package com.opencrm.contract.usage.rating;

import java.util.List;

/** Immutable pinned rate schedule snapshot consumed by {@link UsagePeriodRateCalculator}. */
public record PinnedRateSchedule(
        String rateScheduleUuid,
        int rateScheduleVersion,
        String metricCode,
        String currencyCode,
        UsageTierModel tierModel,
        List<PinnedRateTier> tiers) {
}
