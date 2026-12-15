package com.opencrm.pricing.arrbridge;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * DRG-575 DTOs for deterministic 6-component ARR bridge evaluation.
 */
public final class ArrBridgeDtos {

    private ArrBridgeDtos() {
    }

    public record ArrBridgeLineInput(
            @NotBlank String lineRef,
            @NotNull ArrBridgeLineKind lineKind,
            @NotBlank String currencyCode,
            RenewalDisposition renewalDisposition,
            BigDecimal priorAnnualizedUnitPrice,
            BigDecimal priorQuantity,
            BigDecimal newAnnualizedUnitPrice,
            BigDecimal newQuantity,
            BigDecimal priorRecurringArrOverride,
            BigDecimal newRecurringArrOverride,
            Boolean conversionAnchor,
            Boolean newProduct,
            Boolean listDiscountReset,
            Boolean overrideAppliedAfterCompute,
            Boolean continuingRecurring
    ) {
        /**
         * Legacy 14-argument form. {@code continuingRecurring} is absent, so a non-anchor
         * {@code CONVERSION} line is treated as a retiring source (zero components), as before.
         */
        public ArrBridgeLineInput(
                String lineRef,
                ArrBridgeLineKind lineKind,
                String currencyCode,
                RenewalDisposition renewalDisposition,
                BigDecimal priorAnnualizedUnitPrice,
                BigDecimal priorQuantity,
                BigDecimal newAnnualizedUnitPrice,
                BigDecimal newQuantity,
                BigDecimal priorRecurringArrOverride,
                BigDecimal newRecurringArrOverride,
                Boolean conversionAnchor,
                Boolean newProduct,
                Boolean listDiscountReset,
                Boolean overrideAppliedAfterCompute) {
            this(lineRef, lineKind, currencyCode, renewalDisposition, priorAnnualizedUnitPrice, priorQuantity,
                    newAnnualizedUnitPrice, newQuantity, priorRecurringArrOverride, newRecurringArrOverride,
                    conversionAnchor, newProduct, listDiscountReset, overrideAppliedAfterCompute, null);
        }
    }

    public record ArrBridgeEvaluationRequest(
            @NotNull ArrBridgeOperation operation,
            String currencyCode,
            List<String> policyVersionIds,
            Map<String, BigDecimal> replacedQuantityMap,
            Boolean overrideAppliedAfterCompute,
            @NotEmpty List<@Valid ArrBridgeLineInput> lines
    ) {
    }

    public record ArrBridgeComponents(
            BigDecimal base,
            BigDecimal priceEffect,
            BigDecimal qtyEffect,
            BigDecimal crossSell,
            BigDecimal conversion,
            BigDecimal churn,
            BigDecimal endingArr
    ) {
    }

    public record ArrBridgeLineResult(
            String lineRef,
            ArrBridgeLineKind lineKind,
            RenewalDisposition renewalDisposition,
            String currencyCode,
            ArrBridgeComponents bridge,
            String uncomputedReason,
            List<String> pricingWarnings
    ) {
    }

    public record ArrBridgeEvaluationResponse(
            ArrBridgeOperation operation,
            String currencyCode,
            Instant computedAt,
            List<String> policyVersionIds,
            List<ArrBridgeLineResult> lineResults,
            ArrBridgeComponents rollup,
            String uncomputedReason,
            List<String> pricingWarnings,
            boolean crmPushPerformed
    ) {
    }
}
