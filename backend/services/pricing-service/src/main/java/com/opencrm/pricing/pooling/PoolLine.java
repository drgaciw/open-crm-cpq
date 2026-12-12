package com.opencrm.pricing.pooling;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDate;

/** Opt in with stable quote-line identity and a half-open service window. No client-supplied economics. */
public record PoolLine(String lineId, String version, String channel, String bundleId, String groupId,
                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate start,
                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate endExclusive) {
}
