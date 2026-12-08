package com.opencrm.pricing.amendment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-550 deterministic amendment price policy request and response DTOs.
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
            BigDecimal explicitTerminationFee
    ) {
    }

    /** V14 override evidence echoed when {@link AmendmentPriceMode#OVERRIDE} is evaluated. */
    public record OverrideEvidence(
            String overrideActor,
            String overrideReasonCode,
            BigDecimal overrideValue,
            String approvalRef
    ) {
    }

    /** Deterministic amendment price policy response with SHA-256 traceDigest. */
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
            String traceDigest
    ) {
    }
}
