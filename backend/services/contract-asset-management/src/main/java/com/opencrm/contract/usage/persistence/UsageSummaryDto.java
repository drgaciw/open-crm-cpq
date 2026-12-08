package com.opencrm.contract.usage.persistence;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Read-only tenant-scoped summary of ingested usage, rated billing periods, and capacity true-up assessments.
 */
public record UsageSummaryDto(
        UUID tenantId,
        String subscriptionId,
        String metricCode,
        int ingestedRecordCount,
        BigDecimal totalIngestedQuantity,
        List<RatedUsagePeriodDto> ratedPeriods,
        List<CapacityTrueUpAssessmentDto> trueUpAssessments) {
}
