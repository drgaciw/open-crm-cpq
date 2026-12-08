package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.PinnedRateSchedule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Request DTO to rate a billing period's ingested usage against a pinned {@code RateTier} schedule
 * (DRG-471 / BC-09-03). Deliberately carries NO {@code tenantId}: derived strictly from verified JWT {@code tid}.
 */
public record RateUsagePeriodRequest(
        @NotBlank @Size(max = 128) String subscriptionId,
        @Size(max = 128) String contractId,
        @NotNull LocalDate billingPeriodStart,
        @NotNull LocalDate billingPeriodEnd,
        @NotNull PinnedRateSchedule schedule,
        Boolean includeLateArrivals) {
}
