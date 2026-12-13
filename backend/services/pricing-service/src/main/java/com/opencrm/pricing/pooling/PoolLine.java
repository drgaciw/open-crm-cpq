package com.opencrm.pricing.pooling;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

import static com.opencrm.common.dto.PooledQuote.*;

/** Opt in with stable quote-line identity and a half-open service window. No client-supplied economics. */
public record PoolLine(@Size(max = 128) @Pattern(regexp = KEY) String lineId,
                       @Size(max = 128) @Pattern(regexp = KEY) String version,
                       @Size(max = 128) @Pattern(regexp = KEY) String channel,
                       @Size(max = 128) @Pattern(regexp = KEY) String bundleId,
                       @Size(max = 100) @Pattern(regexp = GROUP) String groupId,
                       @Size(max = 50) @Pattern(regexp = GROUP) String billingUnit,
                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate start,
                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate endExclusive) {
}
