package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.RatedTierSlice;
import com.opencrm.contract.usage.rating.UsagePeriodRateCalculator;
import com.opencrm.contract.usage.rating.UsageTierModel;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Response DTO for a persisted {@link RatedUsagePeriod} (DRG-471 / BC-09-03).
 */
public record RatedUsagePeriodDto(
        UUID id,
        UUID tenantId,
        String subscriptionId,
        String contractId,
        String metricCode,
        LocalDate billingPeriodStart,
        LocalDate billingPeriodEnd,
        BigDecimal totalQuantity,
        int includedRecordCount,
        int excludedLateCount,
        BigDecimal ratedAmount,
        BigDecimal effectiveUnitRate,
        String currencyCode,
        UsageTierModel tierModel,
        String rateScheduleUuid,
        int rateScheduleVersion,
        boolean frozen,
        List<RatedTierSlice> slices,
        String traceDigest,
        String auditEntryHash,
        Instant ratedAt,
        String ratedBy,
        String roundingPolicyVersion) {

    /** Backward-compatible 22-argument constructor defaulting {@code roundingPolicyVersion} to {@code v1}. */
    public RatedUsagePeriodDto(
            UUID id,
            UUID tenantId,
            String subscriptionId,
            String contractId,
            String metricCode,
            LocalDate billingPeriodStart,
            LocalDate billingPeriodEnd,
            BigDecimal totalQuantity,
            int includedRecordCount,
            int excludedLateCount,
            BigDecimal ratedAmount,
            BigDecimal effectiveUnitRate,
            String currencyCode,
            UsageTierModel tierModel,
            String rateScheduleUuid,
            int rateScheduleVersion,
            boolean frozen,
            List<RatedTierSlice> slices,
            String traceDigest,
            String auditEntryHash,
            Instant ratedAt,
            String ratedBy) {
        this(id, tenantId, subscriptionId, contractId, metricCode, billingPeriodStart, billingPeriodEnd,
                totalQuantity, includedRecordCount, excludedLateCount, ratedAmount, effectiveUnitRate,
                currencyCode, tierModel, rateScheduleUuid, rateScheduleVersion, frozen, slices,
                traceDigest, auditEntryHash, ratedAt, ratedBy, UsagePeriodRateCalculator.DEFAULT_ROUNDING_POLICY_VERSION);
    }
}
