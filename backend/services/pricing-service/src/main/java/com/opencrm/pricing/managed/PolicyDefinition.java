package com.opencrm.pricing.managed;

import java.time.LocalDate;
import java.util.List;

/**
 * Tenant snapshot of a line-pricing policy family. The effective window is start-inclusive and
 * end-exclusive. Null region, segment, or deal type is a wildcard.
 */
public record PolicyDefinition(
        String key,
        String name,
        LocalDate effectiveDate,
        LocalDate expirationDate,
        String region,
        String segment,
        String dealType,
        List<Decision> rules) {

    public PolicyDefinition {
        rules = rules == null ? null : List.copyOf(rules);
    }
}
