package com.opencrm.contract.usage.rating;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Pure input to {@link UsagePeriodRateCalculator#rate(UsageRatingInput)}. */
public record UsageRatingInput(
        UUID tenantId,
        String subscriptionId,
        String contractId,
        LocalDate billingPeriodStart,
        LocalDate billingPeriodEnd,
        PinnedRateSchedule schedule,
        List<UsageObservation> observations,
        boolean periodFrozen,
        boolean includeLateArrivals) {
}
