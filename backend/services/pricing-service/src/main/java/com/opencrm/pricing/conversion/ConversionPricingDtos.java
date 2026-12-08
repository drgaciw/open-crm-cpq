package com.opencrm.pricing.conversion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * DRG-573 deterministic on-prem-to-SaaS conversion pricing request and response DTOs.
 */
public final class ConversionPricingDtos {

    private ConversionPricingDtos() {
    }

    /** Supported conversion pricing basis modes. */
    public enum ConversionBasis {
        SPEND_PARITY,
        TARGET_LIST_LESS_DISCOUNT
    }

    /** Deterministic quantity rounding modes for sourceQuantity * quantityMappingRatio (minimum 1). */
    public enum QuantityRoundingMode {
        HALF_UP,
        CEILING,
        FLOOR
    }

    /** Supported opt-in conversion credit entry types (never duplicating MigrationCreditPolicy). */
    public enum ConversionCreditType {
        UNUSED_PREPAID,
        TRADE_IN_PCT_OF_BOOK,
        FIXED
    }

    /** Single explicit opt-in credit entry. */
    public record CreditEntryInput(
            @NotNull ConversionCreditType type,
            String label,
            BigDecimal amount,
            BigDecimal bookValue,
            BigDecimal tradeInPct,
            BigDecimal maxCapAmount
    ) {
    }

    /** Optional cross-agreement credit-transfer snapshot metadata. */
    public record CreditTransferInput(
            String sourceAgreement,
            String targetAgreement,
            LocalDate expiry
    ) {
    }

    /**
     * Stateless conversion pricing evaluation request.
     *
     * <p>No default 2.5x spend-parity multiple, no synthetic target list price, and no default credit
     * rows are ever invented. Missing required basis inputs fail closed with HTTP 422.</p>
     */
    public record ConversionPricingRequest(
            @NotBlank
            @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
            String currencyCode,
            LocalDate effectiveDate,
            ConversionBasis basis,
            BigDecimal sourceQuantity,
            BigDecimal quantityMappingRatio,
            QuantityRoundingMode quantityRoundingMode,
            Integer relationshipVersion,
            BigDecimal priorAnnualMaintenanceSpend,
            BigDecimal spendParityMultiple,
            BigDecimal targetListUnitPrice,
            BigDecimal discountPct,
            @Valid List<CreditEntryInput> credits,
            Boolean capTotalCreditAtGross,
            @Valid CreditTransferInput creditTransfer
    ) {
    }

    /** Itemized credit line in the evaluated conversion credit stack. */
    public record EvaluatedCreditItem(
            ConversionCreditType type,
            String label,
            BigDecimal rawAmount,
            BigDecimal maxCapAmount,
            BigDecimal effectiveAmount
    ) {
    }

    /** Validated cross-agreement credit-transfer snapshot pinned into the pricing result. */
    public record CreditTransferSnapshot(
            String sourceAgreement,
            String targetAgreement,
            LocalDate expiry
    ) {
    }

    /** Deterministic conversion pricing response with pinned mapping, itemized credits, and SHA-256 digest. */
    public record ConversionPricingResponse(
            String currencyCode,
            LocalDate effectiveDate,
            ConversionBasis basis,
            BigDecimal sourceQuantity,
            BigDecimal quantityMappingRatio,
            QuantityRoundingMode quantityRoundingMode,
            Integer relationshipVersion,
            BigDecimal targetQuantity,
            BigDecimal effectiveAnnualUnitPrice,
            BigDecimal effectiveMonthlyUnitPrice,
            BigDecimal grossAnnualAmount,
            boolean capTotalCreditAtGross,
            List<EvaluatedCreditItem> credits,
            BigDecimal requestedTotalCredit,
            BigDecimal appliedTotalCredit,
            BigDecimal unusedCredit,
            BigDecimal netConversionAmount,
            CreditTransferSnapshot creditTransfer,
            String traceDigest
    ) {
    }
}
