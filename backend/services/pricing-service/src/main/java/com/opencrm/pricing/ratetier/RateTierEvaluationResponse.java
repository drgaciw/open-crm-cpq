package com.opencrm.pricing.ratetier;

import com.opencrm.pricing.procedure.PriceElement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Deterministic quoting-time usage-tier evaluation response (DRG-337 / BC-03-12).
 *
 * <p>Carries the schedule pin ({@code scheduleUuid}, {@code scheduleVersion}), {@code PriceElement}s,
 * per-tier breakdowns, and a replayable SHA-256 {@code traceDigest} suitable for quoting-time display
 * and downstream BC-09-03 (DRG-471) handoff.</p>
 */
public record RateTierEvaluationResponse(
        String scheduleUuid,
        int scheduleVersion,
        String tenantId,
        String productExternalId,
        String metricCode,
        String currencyCode,
        RateTierModel tierModel,
        String unitOfMeasure,
        LocalDate asOfDate,
        BigDecimal estimatedQuantity,
        BigDecimal totalAmount,
        BigDecimal effectiveUnitRate,
        List<PriceElement> priceElements,
        List<RateTierBreakdownDto> tierBreakdowns,
        String traceDigest,
        String roundingPolicyVersion) {

    /** Backward-compatible 15-argument constructor defaulting {@code roundingPolicyVersion} to {@code v1}. */
    public RateTierEvaluationResponse(
            String scheduleUuid,
            int scheduleVersion,
            String tenantId,
            String productExternalId,
            String metricCode,
            String currencyCode,
            RateTierModel tierModel,
            String unitOfMeasure,
            LocalDate asOfDate,
            BigDecimal estimatedQuantity,
            BigDecimal totalAmount,
            BigDecimal effectiveUnitRate,
            List<PriceElement> priceElements,
            List<RateTierBreakdownDto> tierBreakdowns,
            String traceDigest) {
        this(scheduleUuid, scheduleVersion, tenantId, productExternalId, metricCode, currencyCode,
                tierModel, unitOfMeasure, asOfDate, estimatedQuantity, totalAmount, effectiveUnitRate,
                priceElements, tierBreakdowns, traceDigest, RateTierEvaluator.DEFAULT_ROUNDING_POLICY_VERSION);
    }
}
