package com.opencrm.pricing.execution;

import java.time.Instant;

/** DRG-972: an audit entry without cost data, served to commercial roles. */
public record PricingAuditEntryDto(
        Long id,
        String uuid,
        String quoteExternalId,
        String customerExternalId,
        Long ruleSetId,
        String inputSnapshot,
        String outputSnapshot,
        String waterfallTrace,
        String rulesFired,
        Long executionTimeMs,
        Instant executedAt,
        String executedBy,
        String configHash,
        String priceBookVersion,
        String procedureVersion,
        String traceStatus) {
}
