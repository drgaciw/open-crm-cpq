package com.opencrm.pricing.amendment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-550 / DRG-1031 deterministic amendment price policy request and response DTOs.
 */
public final class AmendmentPricePolicyDtos {

    private AmendmentPricePolicyDtos() {
    }

    /** Closed 3-mode amendment price policy enum (OQ-550-1; no 4th mode). */
    public enum AmendmentPriceMode {
        RETAIN_CONTRACTED,
        LIST,
        OVERRIDE
    }

    /** Charge type evaluated by the amendment policy. */
    public enum ChargeType {
        RECURRING,
        ONE_TIME
    }

    /** Credit policy for recurring downsells (defaults to NO_CREDIT per A2 / OQ-550-7). */
    public enum CreditPolicy {
        NO_CREDIT,
        PRORATED_CREDIT
    }

    /** Termination fee policy (defaults to NO_FEE per A3 / OQ-550-8). */
    public enum TerminationFeePolicy {
        NO_FEE,
        EXPLICIT_FEE
    }

    /**
     * Stateless amendment price policy evaluation request.
     *
     * <p>{@code priceMode} defaults to {@link AmendmentPriceMode#RETAIN_CONTRACTED},
     * {@code creditPolicy} defaults to {@link CreditPolicy#NO_CREDIT}, and
     * {@code terminationFeePolicy} defaults to {@link TerminationFeePolicy#NO_FEE}.</p>
     */
    public record AmendmentPricePolicyRequest(
            @NotBlank
            @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
            String currencyCode,
            AmendmentPriceMode priceMode,
            ChargeType chargeType,
            @NotNull BigDecimal quantity,
            BigDecimal contractedUnitPrice,
            LocalDate effectiveDate,
            String productExternalId,
            String region,
            String unitOfMeasure,
            Long priceBookId,
            Boolean legalOverridePermitted,
            String overrideActor,
            String overrideReasonCode,
            BigDecimal overrideValue,
            String approvalRef,
            Integer remainingDays,
            Integer billingPeriodDays,
            CreditPolicy creditPolicy,
            TerminationFeePolicy terminationFeePolicy,
            BigDecimal explicitTerminationFee,
            BigDecimal postAmendmentQuantity,
            LocalDate billingPeriodStartDate,
            LocalDate billingPeriodEndDate,
            Integer fullFollowingPeriods,
            String quoteId,
            Integer revision,
            String pricingDigest
    ) {
        /** Backward-compatible 20-arg constructor preserving existing DRG-550/1007 callers and tests. */
        public AmendmentPricePolicyRequest(
                String currencyCode,
                AmendmentPriceMode priceMode,
                ChargeType chargeType,
                BigDecimal quantity,
                BigDecimal contractedUnitPrice,
                LocalDate effectiveDate,
                String productExternalId,
                String region,
                String unitOfMeasure,
                Long priceBookId,
                Boolean legalOverridePermitted,
                String overrideActor,
                String overrideReasonCode,
                BigDecimal overrideValue,
                String approvalRef,
                Integer remainingDays,
                Integer billingPeriodDays,
                CreditPolicy creditPolicy,
                TerminationFeePolicy terminationFeePolicy,
                BigDecimal explicitTerminationFee) {
            this(currencyCode, priceMode, chargeType, quantity, contractedUnitPrice, effectiveDate,
                    productExternalId, region, unitOfMeasure, priceBookId, legalOverridePermitted,
                    overrideActor, overrideReasonCode, overrideValue, approvalRef, remainingDays,
                    billingPeriodDays, creditPolicy, terminationFeePolicy, explicitTerminationFee,
                    null, null, null, null, null, null, null);
        }
    }

    /** V14 override evidence echoed when {@link AmendmentPriceMode#OVERRIDE} is evaluated. */
    public record OverrideEvidence(
            String overrideActor,
            String overrideReasonCode,
            BigDecimal overrideValue,
            String approvalRef
    ) {
    }

    /** Deterministic amendment price policy response with separated A5 settlement fields and SHA-256 traceDigest. */
    public record AmendmentPricePolicyResponse(
            String currencyCode,
            AmendmentPriceMode priceMode,
            ChargeType chargeType,
            CreditPolicy creditPolicy,
            TerminationFeePolicy terminationFeePolicy,
            BigDecimal quantity,
            BigDecimal effectiveUnitPrice,
            String resolvedPriceBookVersionId,
            BigDecimal resolvedListUnitPrice,
            Integer remainingDays,
            Integer billingPeriodDays,
            BigDecimal prorationFactor,
            BigDecimal grossAmount,
            BigDecimal creditAmount,
            BigDecimal terminationFeeAmount,
            BigDecimal netAmount,
            OverrideEvidence overrideEvidence,
            String traceDigest,
            BigDecimal recurringRunRate,
            BigDecimal unusedServiceCredit,
            BigDecimal amountDueNow,
            Integer openingStubDays,
            BigDecimal openingStubAmount,
            BigDecimal followingPeriodsAmount
    ) {
        /** Backward-compatible 18-arg constructor preserving legacy callers. */
        public AmendmentPricePolicyResponse(
                String currencyCode,
                AmendmentPriceMode priceMode,
                ChargeType chargeType,
                CreditPolicy creditPolicy,
                TerminationFeePolicy terminationFeePolicy,
                BigDecimal quantity,
                BigDecimal effectiveUnitPrice,
                String resolvedPriceBookVersionId,
                BigDecimal resolvedListUnitPrice,
                Integer remainingDays,
                Integer billingPeriodDays,
                BigDecimal prorationFactor,
                BigDecimal grossAmount,
                BigDecimal creditAmount,
                BigDecimal terminationFeeAmount,
                BigDecimal netAmount,
                OverrideEvidence overrideEvidence,
                String traceDigest) {
            this(currencyCode, priceMode, chargeType, creditPolicy, terminationFeePolicy, quantity,
                    effectiveUnitPrice, resolvedPriceBookVersionId, resolvedListUnitPrice, remainingDays,
                    billingPeriodDays, prorationFactor, grossAmount, creditAmount, terminationFeeAmount,
                    netAmount, overrideEvidence, traceDigest, null, creditAmount, netAmount, null, null, null);
        }
    }
}
