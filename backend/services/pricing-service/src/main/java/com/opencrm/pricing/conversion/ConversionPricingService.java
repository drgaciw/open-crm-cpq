package com.opencrm.pricing.conversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionBasis;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditEntryInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferSnapshot;
import com.opencrm.pricing.conversion.ConversionPricingDtos.EvaluatedCreditItem;
import com.opencrm.pricing.conversion.ConversionPricingDtos.QuantityRoundingMode;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger.CreditConsumptionClaim;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * DRG-573 deterministic on-prem-to-SaaS conversion pricing evaluator.
 *
 * <p>Enforces pinned {@code quantityMappingRatio}, explicit {@code SPEND_PARITY} multiple (never
 * hard-coding 2.5x), explicit {@code TARGET_LIST_LESS_DISCOUNT} target list price (never inventing a
 * price), default-empty opt-in credit stack (never duplicating {@code MigrationCreditPolicy}),
 * validated cross-agreement credit-transfer snapshots, and canonical SHA-256 {@code traceDigest}.</p>
 */
@Service
public class ConversionPricingService {

    public static final String QUANTITY_MAPPING_REQUIRED = "QUANTITY_MAPPING_REQUIRED";
    public static final String SPEND_PARITY_MULTIPLE_REQUIRED = "SPEND_PARITY_MULTIPLE_REQUIRED";
    public static final String UNRESOLVED_BASIS = "UNRESOLVED_BASIS";
    public static final String INVALID_CREDIT_TRANSFER = "INVALID_CREDIT_TRANSFER";
    public static final String INVALID_CONVERSION_INPUT = "INVALID_CONVERSION_INPUT";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);

    private final CurrencyRounding currencyRounding;
    private final MigrationCreditConsumptionLedger creditLedger;

    public ConversionPricingService() {
        this(new CurrencyRounding(RoundingMode.HALF_UP), null);
    }

    public ConversionPricingService(CurrencyRounding currencyRounding) {
        this(currencyRounding, null);
    }

    public ConversionPricingService(
            CurrencyRounding currencyRounding,
            MigrationCreditConsumptionLedger creditLedger) {
        this.currencyRounding = currencyRounding != null
                ? currencyRounding
                : new CurrencyRounding(RoundingMode.HALF_UP);
        this.creditLedger = creditLedger;
    }

    @Autowired
    ConversionPricingService(
            ObjectProvider<CurrencyRounding> currencyRoundingProvider,
            ObjectProvider<MigrationCreditConsumptionLedger> creditLedgerProvider) {
        this(
                currencyRoundingProvider == null ? null : currencyRoundingProvider.getIfAvailable(),
                creditLedgerProvider == null ? null : creditLedgerProvider.getIfAvailable());
    }

    public ConversionPricingResponse evaluate(ConversionPricingRequest request) {
        if (request == null) {
            throw unprocessable("Conversion pricing request is required", INVALID_CONVERSION_INPUT);
        }
        String currencyCode = validateCurrency(request.currencyCode());
        LocalDate effectiveDate = request.effectiveDate();

        if (request.sourceQuantity() == null || request.sourceQuantity().signum() <= 0) {
            throw unprocessable("sourceQuantity must be > 0", INVALID_CONVERSION_INPUT);
        }
        if (request.quantityMappingRatio() == null || request.quantityMappingRatio().signum() <= 0) {
            throw unprocessable(
                    "Explicit positive quantityMappingRatio is required for conversion pricing",
                    QUANTITY_MAPPING_REQUIRED);
        }
        if (request.relationshipVersion() != null && request.relationshipVersion() < 1) {
            throw unprocessable("relationshipVersion must be >= 1 when supplied", INVALID_CONVERSION_INPUT);
        }

        QuantityRoundingMode roundingMode = request.quantityRoundingMode() == null
                ? QuantityRoundingMode.HALF_UP
                : request.quantityRoundingMode();
        BigDecimal rawTargetQty = request.sourceQuantity()
                .multiply(request.quantityMappingRatio(), MathContext.DECIMAL128)
                .setScale(0, toJavaRoundingMode(roundingMode));
        BigDecimal targetQuantity = rawTargetQty.compareTo(BigDecimal.ONE) < 0 ? BigDecimal.ONE : rawTargetQty;

        ConversionBasis basis = request.basis();
        if (basis == null) {
            throw unprocessable("Explicit conversion pricing basis is required", UNRESOLVED_BASIS);
        }

        BigDecimal zeroMoney = money(BigDecimal.ZERO, currencyCode);
        BigDecimal grossAnnualAmount;
        BigDecimal effectiveAnnualUnitPrice;
        BigDecimal effectiveMonthlyUnitPrice;

        if (basis == ConversionBasis.SPEND_PARITY) {
            if (request.spendParityMultiple() == null || request.spendParityMultiple().signum() <= 0) {
                throw unprocessable(
                        "Explicit positive spendParityMultiple is required for SPEND_PARITY; no default multiple is invented",
                        SPEND_PARITY_MULTIPLE_REQUIRED);
            }
            if (request.priorAnnualMaintenanceSpend() == null
                    || request.priorAnnualMaintenanceSpend().signum() <= 0) {
                throw unprocessable(
                        "Positive priorAnnualMaintenanceSpend is required for SPEND_PARITY",
                        UNRESOLVED_BASIS);
            }
            grossAnnualAmount = money(request.priorAnnualMaintenanceSpend()
                    .multiply(request.spendParityMultiple(), MathContext.DECIMAL128), currencyCode);
            effectiveAnnualUnitPrice = grossAnnualAmount.divide(targetQuantity, 4, RoundingMode.HALF_UP);
            effectiveMonthlyUnitPrice = money(grossAnnualAmount.divide(
                    targetQuantity.multiply(TWELVE), MathContext.DECIMAL128), currencyCode);
        } else {
            if (request.targetListUnitPrice() == null || request.targetListUnitPrice().signum() < 0) {
                throw unprocessable(
                        "Explicit targetListUnitPrice (>= 0) is required for TARGET_LIST_LESS_DISCOUNT; no list price is invented",
                        UNRESOLVED_BASIS);
            }
            BigDecimal discountPct = request.discountPct() == null ? BigDecimal.ZERO : request.discountPct();
            if (discountPct.signum() < 0 || discountPct.compareTo(ONE_HUNDRED) > 0) {
                throw unprocessable("discountPct must be between 0 and 100", INVALID_CONVERSION_INPUT);
            }
            BigDecimal netFactor = BigDecimal.ONE.subtract(
                    discountPct.divide(ONE_HUNDRED, MathContext.DECIMAL128), MathContext.DECIMAL128);
            effectiveAnnualUnitPrice = request.targetListUnitPrice()
                    .multiply(netFactor, MathContext.DECIMAL128)
                    .setScale(4, RoundingMode.HALF_UP);
            grossAnnualAmount = money(request.targetListUnitPrice()
                    .multiply(targetQuantity, MathContext.DECIMAL128)
                    .multiply(netFactor, MathContext.DECIMAL128), currencyCode);
            effectiveMonthlyUnitPrice = money(
                    effectiveAnnualUnitPrice.divide(TWELVE, MathContext.DECIMAL128), currencyCode);
        }

        // Cross-agreement credit-transfer validation
        CreditTransferSnapshot creditTransfer = validateCreditTransfer(request.creditTransfer(), effectiveDate);

        // Opt-in credit stack (default empty)
        boolean capAtGross = request.capTotalCreditAtGross() == null || request.capTotalCreditAtGross();
        List<EvaluatedCreditItem> evaluatedCredits = evaluateCredits(
                request.credits(), currencyCode, creditTransfer, grossAnnualAmount);

        BigDecimal requestedTotalCredit = zeroMoney;
        for (EvaluatedCreditItem item : evaluatedCredits) {
            requestedTotalCredit = money(requestedTotalCredit.add(item.effectiveAmount()), currencyCode);
        }

        BigDecimal appliedTotalCredit;
        BigDecimal unusedCredit;
        BigDecimal netConversionAmount;
        if (capAtGross) {
            appliedTotalCredit = requestedTotalCredit.min(grossAnnualAmount);
            unusedCredit = money(requestedTotalCredit.subtract(appliedTotalCredit), currencyCode);
            netConversionAmount = money(grossAnnualAmount.subtract(appliedTotalCredit), currencyCode);
        } else {
            appliedTotalCredit = requestedTotalCredit;
            BigDecimal rawNet = money(grossAnnualAmount.subtract(appliedTotalCredit), currencyCode);
            if (rawNet.signum() < 0) {
                netConversionAmount = zeroMoney;
                unusedCredit = rawNet.negate();
            } else {
                netConversionAmount = rawNet;
                unusedCredit = zeroMoney;
            }
        }

        BigDecimal ongoingRecurringAnnualAmount = grossAnnualAmount;
        BigDecimal displayedMonthlyAnnualizedTotal = money(targetQuantity
                .multiply(effectiveMonthlyUnitPrice, MathContext.DECIMAL128)
                .multiply(TWELVE, MathContext.DECIMAL128), currencyCode);
        BigDecimal displayToAuthoritativeReconciliationDelta = money(
                grossAnnualAmount.subtract(displayedMonthlyAnnualizedTotal), currencyCode);

        String traceDigest = computeDigest(
                currencyCode, effectiveDate, basis, request.sourceQuantity(), request.quantityMappingRatio(),
                roundingMode, request.relationshipVersion(), request.priorAnnualMaintenanceSpend(),
                request.spendParityMultiple(), request.targetListUnitPrice(), request.discountPct(),
                targetQuantity, effectiveAnnualUnitPrice, effectiveMonthlyUnitPrice, grossAnnualAmount,
                capAtGross, evaluatedCredits, requestedTotalCredit, appliedTotalCredit, unusedCredit,
                netConversionAmount, creditTransfer);

        return new ConversionPricingResponse(
                currencyCode,
                effectiveDate,
                basis,
                request.sourceQuantity(),
                request.quantityMappingRatio(),
                roundingMode,
                request.relationshipVersion(),
                targetQuantity,
                effectiveAnnualUnitPrice,
                effectiveMonthlyUnitPrice,
                grossAnnualAmount,
                capAtGross,
                List.copyOf(evaluatedCredits),
                requestedTotalCredit,
                appliedTotalCredit,
                unusedCredit,
                netConversionAmount,
                creditTransfer,
                traceDigest,
                ongoingRecurringAnnualAmount,
                displayedMonthlyAnnualizedTotal,
                displayToAuthoritativeReconciliationDelta
        );
    }

    /**
     * Read-only tenant-scoped conversion preview used by {@link ConversionPricingController#evaluate}.
     * Never writes to {@link MigrationCreditConsumptionLedger}, yet enforces tenant identity and
     * rejects already-consumed credits (409) when any positive credit entry supplies a {@code creditRef}.
     */
    @Transactional(readOnly = true)
    public ConversionPricingResponse evaluateForTenant(String tenantId, ConversionPricingRequest request) {
        ConversionPricingResponse evaluated = evaluate(request);
        List<EvaluatedCreditItem> referencedPositiveCredits = evaluated.credits().stream()
                .filter(item -> item.effectiveAmount().signum() > 0 && item.creditRef() != null)
                .toList();
        if (referencedPositiveCredits.isEmpty()) {
            return evaluated;
        }
        if (creditLedger == null) {
            throw new BusinessException(
                    "Migration credit consumption ledger is unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    MigrationCreditConsumptionLedger.ERR_LEDGER_UNAVAILABLE);
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException(
                    "Verified tenant identity is required to preview conversion credits",
                    HttpStatus.FORBIDDEN,
                    MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
        }
        String normalizedTenant = tenantId.trim();
        for (EvaluatedCreditItem item : referencedPositiveCredits) {
            if (creditLedger.isConsumed(normalizedTenant, item.creditRef())) {
                throw new BusinessException(
                        "Migration credit '" + item.creditRef() + "' was already consumed",
                        HttpStatus.CONFLICT,
                        MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
            }
        }
        return evaluated;
    }

    /**
     * Evaluates an immediate conversion and atomically claims every positive credit with a {@code creditRef}
     * in the shared persistent {@link MigrationCreditConsumptionLedger} ({@code pricing.migration_credit_consumptions})
     * so neither repeated immediate conversions nor phased hybrid migration retries can double-consume credits.
     */
    @Transactional
    public ConversionPricingResponse consumeCredits(
            String tenantId,
            String actorId,
            ConversionPricingRequest request) {
        if (creditLedger == null) {
            throw new BusinessException(
                    "Migration credit consumption ledger is unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    MigrationCreditConsumptionLedger.ERR_LEDGER_UNAVAILABLE);
        }
        if (tenantId == null || tenantId.isBlank() || MigrationCreditConsumptionLedger.isForbiddenActor(actorId)) {
            throw new BusinessException(
                    "Verified tenant and actor identity are required to consume conversion credits",
                    HttpStatus.FORBIDDEN,
                    MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
        }
        ConversionPricingResponse evaluated = evaluate(request);
        if (evaluated.appliedTotalCredit().signum() <= 0) {
            return evaluated;
        }
        String normalizedTenant = tenantId.trim();
        String normalizedActor = actorId.trim();
        BigDecimal remainingBudget = evaluated.appliedTotalCredit();
        Set<String> seenCreditRefs = new HashSet<>();
        for (EvaluatedCreditItem item : evaluated.credits()) {
            if (item.effectiveAmount().signum() <= 0 || remainingBudget.signum() <= 0) {
                continue;
            }
            if (item.creditRef() == null || item.creditRef().isBlank()) {
                throw unprocessable(
                        "Explicit creditRef is required on each positive credit entry when committing consumption",
                        MigrationCreditConsumptionLedger.ERR_CREDIT_REF_REQUIRED);
            }
            String creditRef = item.creditRef().trim();
            if (!seenCreditRefs.add(creditRef)) {
                throw new BusinessException(
                        "Migration credit '" + creditRef + "' cannot be claimed more than once in the same conversion",
                        HttpStatus.CONFLICT,
                        MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
            }
            String sourceAgreement = item.source() != null
                    ? item.source()
                    : (evaluated.creditTransfer() != null ? evaluated.creditTransfer().sourceAgreement() : null);
            String targetAgreement = item.target() != null
                    ? item.target()
                    : (evaluated.creditTransfer() != null ? evaluated.creditTransfer().targetAgreement() : null);
            if (sourceAgreement == null || sourceAgreement.isBlank()
                    || targetAgreement == null || targetAgreement.isBlank()) {
                throw unprocessable(
                        "Source and target agreements (per-credit or creditTransfer) are required when consuming conversion credits",
                        INVALID_CREDIT_TRANSFER);
            }
            BigDecimal claimAmount = item.effectiveAmount().min(remainingBudget);
            remainingBudget = money(remainingBudget.subtract(claimAmount), evaluated.currencyCode());
            creditLedger.consumeOnce(new CreditConsumptionClaim(
                    normalizedTenant,
                    creditRef,
                    sourceAgreement,
                    targetAgreement,
                    claimAmount,
                    evaluated.currencyCode(),
                    MigrationCreditConsumptionLedger.CHANNEL_IMMEDIATE_CONVERSION,
                    normalizedActor));
        }
        return evaluated;
    }

    private List<EvaluatedCreditItem> evaluateCredits(
            List<CreditEntryInput> credits,
            String currencyCode,
            CreditTransferSnapshot creditTransfer,
            BigDecimal grossAnnualAmount) {
        if (credits == null || credits.isEmpty()) {
            return List.of();
        }
        List<EvaluatedCreditItem> result = new ArrayList<>(credits.size());
        Set<String> seenCreditRefs = new HashSet<>();
        BigDecimal remainingGrossBudget = money(grossAnnualAmount, currencyCode);
        for (CreditEntryInput entry : credits) {
            if (entry == null || entry.type() == null) {
                throw unprocessable("Credit entry and credit type must not be null", INVALID_CONVERSION_INPUT);
            }
            if (entry.maxCapAmount() != null && entry.maxCapAmount().signum() < 0) {
                throw unprocessable("Credit maxCapAmount must be >= 0 when supplied", INVALID_CONVERSION_INPUT);
            }
            BigDecimal rawAmount = switch (entry.type()) {
                case UNUSED_PREPAID, FIXED -> {
                    if (entry.amount() == null || entry.amount().signum() < 0) {
                        throw unprocessable(entry.type() + " credit requires amount >= 0", INVALID_CONVERSION_INPUT);
                    }
                    yield money(entry.amount(), currencyCode);
                }
                case TRADE_IN_PCT_OF_BOOK -> {
                    if (entry.bookValue() == null || entry.bookValue().signum() < 0) {
                        throw unprocessable("TRADE_IN_PCT_OF_BOOK credit requires bookValue >= 0",
                                INVALID_CONVERSION_INPUT);
                    }
                    if (entry.tradeInPct() == null
                            || entry.tradeInPct().signum() < 0
                            || entry.tradeInPct().compareTo(ONE_HUNDRED) > 0) {
                        throw unprocessable("TRADE_IN_PCT_OF_BOOK credit requires tradeInPct between 0 and 100",
                                INVALID_CONVERSION_INPUT);
                    }
                    yield money(entry.bookValue()
                            .multiply(entry.tradeInPct(), MathContext.DECIMAL128)
                            .divide(ONE_HUNDRED, MathContext.DECIMAL128), currencyCode);
                }
            };
            BigDecimal cap = entry.maxCapAmount() == null ? null : money(entry.maxCapAmount(), currencyCode);
            BigDecimal effective = cap == null ? rawAmount : rawAmount.min(cap);
            String label = (entry.label() == null || entry.label().isBlank())
                    ? entry.type().name()
                    : entry.label().trim();
            String creditRef = (entry.creditRef() == null || entry.creditRef().isBlank())
                    ? null
                    : entry.creditRef().trim();
            if (creditRef != null && !seenCreditRefs.add(creditRef)) {
                throw new BusinessException(
                        "Migration credit '" + creditRef + "' cannot appear more than once in the same conversion",
                        HttpStatus.CONFLICT,
                        MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
            }
            String source = (entry.sourceAgreement() != null && !entry.sourceAgreement().isBlank())
                    ? entry.sourceAgreement().trim()
                    : (creditTransfer != null ? creditTransfer.sourceAgreement() : null);
            String target = (entry.targetAgreement() != null && !entry.targetAgreement().isBlank())
                    ? entry.targetAgreement().trim()
                    : (creditTransfer != null ? creditTransfer.targetAgreement() : null);
            if (source != null && target != null && source.equals(target)) {
                throw unprocessable("Per-credit source and target agreements must differ", INVALID_CREDIT_TRANSFER);
            }
            BigDecimal appliedForItem = effective.min(remainingGrossBudget);
            remainingGrossBudget = money(remainingGrossBudget.subtract(appliedForItem), currencyCode);
            BigDecimal remainingValue = money(effective.subtract(appliedForItem), currencyCode);
            result.add(new EvaluatedCreditItem(
                    entry.type(), label, rawAmount, cap, effective, creditRef, source, target, remainingValue));
        }
        return result;
    }

    private CreditTransferSnapshot validateCreditTransfer(CreditTransferInput transfer, LocalDate effectiveDate) {
        if (transfer == null) {
            return null;
        }
        if (transfer.sourceAgreement() == null || transfer.sourceAgreement().isBlank()) {
            throw unprocessable("creditTransfer.sourceAgreement must be non-blank", INVALID_CREDIT_TRANSFER);
        }
        if (transfer.targetAgreement() == null || transfer.targetAgreement().isBlank()) {
            throw unprocessable("creditTransfer.targetAgreement must be non-blank", INVALID_CREDIT_TRANSFER);
        }
        String source = transfer.sourceAgreement().trim();
        String target = transfer.targetAgreement().trim();
        if (source.equals(target)) {
            throw unprocessable("creditTransfer sourceAgreement and targetAgreement must differ",
                    INVALID_CREDIT_TRANSFER);
        }
        if (transfer.expiry() == null) {
            throw unprocessable("creditTransfer.expiry is required", INVALID_CREDIT_TRANSFER);
        }
        if (effectiveDate != null && transfer.expiry().isBefore(effectiveDate)) {
            throw unprocessable(
                    "creditTransfer.expiry (" + transfer.expiry() + ") must not be before effectiveDate ("
                            + effectiveDate + ")",
                    INVALID_CREDIT_TRANSFER);
        }
        return new CreditTransferSnapshot(source, target, transfer.expiry());
    }

    private static RoundingMode toJavaRoundingMode(QuantityRoundingMode mode) {
        return switch (mode) {
            case HALF_UP -> RoundingMode.HALF_UP;
            case CEILING -> RoundingMode.CEILING;
            case FLOOR -> RoundingMode.FLOOR;
        };
    }

    private static String validateCurrency(String currencyCode) {
        if (currencyCode == null || !currencyCode.trim().matches("^[A-Z]{3}$")) {
            throw unprocessable("currencyCode must be three upper-case letters", INVALID_CONVERSION_INPUT);
        }
        String normalized = currencyCode.trim();
        try {
            CurrencyRounding.fractionDigitsOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw unprocessable(ex.getMessage(), INVALID_CONVERSION_INPUT);
        }
        return normalized;
    }

    private BigDecimal money(BigDecimal value, String currencyCode) {
        return currencyRounding.round(value, currencyCode);
    }

    private static String formatDecimal(BigDecimal value) {
        return value == null ? "null" : value.stripTrailingZeros().toPlainString();
    }

    private static BusinessException unprocessable(String message, String errorCode) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
    }

    private static String computeDigest(
            String currencyCode,
            LocalDate effectiveDate,
            ConversionBasis basis,
            BigDecimal sourceQuantity,
            BigDecimal quantityMappingRatio,
            QuantityRoundingMode roundingMode,
            Integer relationshipVersion,
            BigDecimal priorAnnualMaintenanceSpend,
            BigDecimal spendParityMultiple,
            BigDecimal targetListUnitPrice,
            BigDecimal discountPct,
            BigDecimal targetQuantity,
            BigDecimal effectiveAnnualUnitPrice,
            BigDecimal effectiveMonthlyUnitPrice,
            BigDecimal grossAnnualAmount,
            boolean capAtGross,
            List<EvaluatedCreditItem> credits,
            BigDecimal requestedTotalCredit,
            BigDecimal appliedTotalCredit,
            BigDecimal unusedCredit,
            BigDecimal netConversionAmount,
            CreditTransferSnapshot transfer) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("v1|conversion")
                .append("|ccy=").append(currencyCode)
                .append("|effDate=").append(effectiveDate == null ? "null" : effectiveDate)
                .append("|basis=").append(basis.name())
                .append("|srcQty=").append(formatDecimal(sourceQuantity))
                .append("|ratio=").append(formatDecimal(quantityMappingRatio))
                .append("|round=").append(roundingMode.name())
                .append("|relVer=").append(relationshipVersion == null ? "null" : relationshipVersion)
                .append("|priorMaint=").append(formatDecimal(priorAnnualMaintenanceSpend))
                .append("|parityMult=").append(formatDecimal(spendParityMultiple))
                .append("|listUnit=").append(formatDecimal(targetListUnitPrice))
                .append("|discPct=").append(formatDecimal(discountPct))
                .append("|capGross=").append(capAtGross);
        sb.append("|credits=[");
        for (EvaluatedCreditItem c : credits) {
            sb.append(c.type().name())
                    .append(':').append(c.label())
                    .append(':').append(c.rawAmount().toPlainString())
                    .append(':').append(c.maxCapAmount() == null ? "null" : c.maxCapAmount().toPlainString())
                    .append(':').append(c.effectiveAmount().toPlainString());
            if (c.creditRef() != null) {
                sb.append(':').append(c.creditRef());
            }
            if (c.source() != null || c.target() != null) {
                sb.append(':').append(c.source() == null ? "" : c.source())
                        .append("->").append(c.target() == null ? "" : c.target());
            }
            if (c.remainingValue() != null) {
                sb.append(":rem=").append(c.remainingValue().toPlainString());
            }
            sb.append(';');
        }
        sb.append("]|transfer=");
        if (transfer == null) {
            sb.append("null");
        } else {
            sb.append(transfer.sourceAgreement()).append("->")
                    .append(transfer.targetAgreement()).append('@').append(transfer.expiry());
        }
        sb.append("|out=")
                .append("tgtQty=").append(targetQuantity.toPlainString())
                .append(",annUnit=").append(effectiveAnnualUnitPrice.toPlainString())
                .append(",moUnit=").append(effectiveMonthlyUnitPrice.toPlainString())
                .append(",gross=").append(grossAnnualAmount.toPlainString())
                .append(",reqCred=").append(requestedTotalCredit.toPlainString())
                .append(",appCred=").append(appliedTotalCredit.toPlainString())
                .append(",unusedCred=").append(unusedCredit.toPlainString())
                .append(",net=").append(netConversionAmount.toPlainString());
        return sha256(sb.toString());
    }

    private static String sha256(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every JVM", e);
        }
    }
}
