package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Pure ingested usage reading observation preserving its true measurement window and late-arrival flag. */
public record UsageObservation(
        UUID usageRecordId,
        BigDecimal quantity,
        Instant windowStart,
        Instant windowEnd,
        boolean lateArrival) {
}
