package com.opencrm.pricing.amendment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPriceMode;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyResponse;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.ChargeType;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.CreditPolicy;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.OverrideEvidence;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.TerminationFeePolicy;
import com.opencrm.pricing.amendment.ApprovalRefVerifier.ApprovalRefVerificationResult;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.renewal.PriceBookAsOfClient;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * DRG-550 deterministic amendment price policy evaluator.
 *
 * <p>Implements the closed 3-mode policy ({@code RETAIN_CONTRACTED} default, {@code LIST} via
 * {@link PriceBookAsOfClient} fail-closed with {@code UNRESOLVED_BASIS}, {@code OVERRIDE} fail-closed
 * on legal override permission and V14 fields), enforces {@code NO_CREDIT} &amp; {@code NO_FEE}
 * defaults, refuses negative {@code ONE_TIME} charges ({@code NEGATIVE_ONE_TIME_FORBIDDEN}), wraps
 * accepted day-stub proration inputs, and emits a canonical SHA-256 {@code traceDigest}.</p>
 */
@Service
public class AmendmentPricePolicyService {

    public static final String CONTRACTED_RATE_REQUIRED = "CONTRACTED_RATE_REQUIRED";
    public static final String UNRESOLVED_BASIS = "UNRESOLVED_BASIS";
    public static final String OVERRIDE_LEGAL_PERMISSION_REQUIRED = "OVERRIDE_LEGAL_PERMISSION_REQUIRED";
    public static final String OVERRIDE_V14_FIELDS_REQUIRED = "OVERRIDE_V14_FIELDS_REQUIRED";
    public static final String NEGATIVE_ONE_TIME_FORBIDDEN = "NEGATIVE_ONE_TIME_FORBIDDEN";
    public static final String INVALID_AMENDMENT_PRICE_INPUT = "INVALID_AMENDMENT_PRICE_INPUT";
    public static final String PRICEBOOK_CURRENCY_MISMATCH = "PRICEBOOK_CURRENCY_MISMATCH";
    public static final String PRICEBOOK_REGION_MISMATCH = "PRICEBOOK_REGION_MISMATCH";
    public static final String PRICEBOOK_INACTIVE = "PRICEBOOK_INACTIVE";
    public static final String OVERRIDE_APPROVAL_TENANT_REQUIRED = "OVERRIDE_APPROVAL_TENANT_REQUIRED";
    public static final String APPROVAL_REF_NOT_FOUND = "APPROVAL_REF_NOT_FOUND";
    public static final String APPROVAL_REF_TENANT_MISMATCH = "APPROVAL_REF_TENANT_MISMATCH";
    public static final String APPROVAL_REF_NOT_APPROVED = "APPROVAL_REF_NOT_APPROVED";
    public static final String APPROVAL_REF_SUPERSEDED = "APPROVAL_REF_SUPERSEDED";
    public static final String APPROVAL_REF_BINDING_MISMATCH = "APPROVAL_REF_BINDING_MISMATCH";
    public static final String APPROVAL_VERIFIER_UNAVAILABLE = "APPROVAL_VERIFIER_UNAVAILABLE";

    private static final BigDecimal FULL_PRORATION = BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP);

    private final ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient;
    private final ObjectProvider<ApprovalRefVerifier> approvalRefVerifier;
    private final CurrencyRounding currencyRounding;

    @Autowired
    public AmendmentPricePolicyService(
            ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient,
            ObjectProvider<ApprovalRefVerifier> approvalRefVerifier,
            ObjectProvider<CurrencyRounding> currencyRoundingProvider) {
        this(
                priceBookAsOfClient,
                approvalRefVerifier,
                currencyRoundingProvider == null ? null : currencyRoundingProvider.getIfAvailable());
    }

    public AmendmentPricePolicyService(
            ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient,
            ObjectProvider<ApprovalRefVerifier> approvalRefVerifier,
            CurrencyRounding currencyRounding) {
        this.priceBookAsOfClient = priceBookAsOfClient;
        this.approvalRefVerifier = approvalRefVerifier;
        this.currencyRounding = currencyRounding != null
                ? currencyRounding
                : new CurrencyRounding(RoundingMode.HALF_UP);
    }

    public AmendmentPricePolicyService(ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient) {
        this(priceBookAsOfClient, null, (CurrencyRounding) null);
    }

    static AmendmentPricePolicyService withoutPriceBookClient() {
        return withPriceBookAsOfClient(null);
    }

    static AmendmentPricePolicyService withPriceBookAsOfClient(PriceBookAsOfClient client) {
        return new AmendmentPricePolicyService(new SingleObjectProvider<>(client), null, (CurrencyRounding) null);
    }

    static AmendmentPricePolicyService withApprovalRefVerifier(ApprovalRefVerifier verifier) {
        return new AmendmentPricePolicyService(null, new SingleObjectProvider<>(verifier), (CurrencyRounding) null);
    }

    static AmendmentPricePolicyService withDependencies(
            PriceBookAsOfClient priceBookClient,
            ApprovalRefVerifier verifier,
            CurrencyRounding currencyRounding) {
        return new AmendmentPricePolicyService(
                new SingleObjectProvider<>(priceBookClient),
                new SingleObjectProvider<>(verifier),
                currencyRounding);
    }

    public AmendmentPricePolicyResponse evaluate(AmendmentPricePolicyRequest request) {
        return evaluate(request, null);
    }

    public AmendmentPricePolicyResponse evaluate(AmendmentPricePolicyRequest request, String tenantId) {
        if (request == null) {
            throw unprocessable("Amendment price policy request is required", INVALID_AMENDMENT_PRICE_INPUT);
        }
        String currencyCode = validateCurrency(request.currencyCode());
        AmendmentPriceMode mode = request.priceMode() == null
                ? AmendmentPriceMode.RETAIN_CONTRACTED
                : request.priceMode();
        ChargeType chargeType = request.chargeType() == null ? ChargeType.RECURRING : request.chargeType();
        CreditPolicy creditPolicy = request.creditPolicy() == null ? CreditPolicy.NO_CREDIT : request.creditPolicy();
        TerminationFeePolicy terminationFeePolicy = request.terminationFeePolicy() == null
                ? TerminationFeePolicy.NO_FEE
                : request.terminationFeePolicy();

        BigDecimal quantity = request.quantity();
        if (quantity == null) {
            throw unprocessable("quantity is required", INVALID_AMENDMENT_PRICE_INPUT);
        }
        if (chargeType == ChargeType.ONE_TIME && quantity.signum() < 0) {
            throw unprocessable("Negative ONE_TIME charge quantity is forbidden (OQ-550-12)",
                    NEGATIVE_ONE_TIME_FORBIDDEN);
        }

        // Resolve unit price strictly per closed 3-mode policy
        BigDecimal effectiveUnitPrice;
        String resolvedPriceBookVersionId = null;
        BigDecimal resolvedListUnitPrice = null;
        OverrideEvidence overrideEvidence = null;

        switch (mode) {
            case RETAIN_CONTRACTED -> {
                if (request.contractedUnitPrice() == null || request.contractedUnitPrice().signum() < 0) {
                    throw unprocessable("contractedUnitPrice (>= 0) is required for RETAIN_CONTRACTED mode",
                            CONTRACTED_RATE_REQUIRED);
                }
                effectiveUnitPrice = unitScale(request.contractedUnitPrice());
            }
            case LIST -> {
                PriceBookAsOfClient client = priceBookAsOfClient == null ? null : priceBookAsOfClient.getIfAvailable();
                if (client == null
                        || request.effectiveDate() == null
                        || isBlank(request.productExternalId())
                        || (request.priceBookId() != null && request.priceBookId() <= 0)) {
                    throw unprocessable(
                            "LIST mode requires PriceBookAsOfClient, effectiveDate, and productExternalId; no fallback to contracted price",
                            UNRESOLVED_BASIS);
                }
                String requestedRegion = blankToNull(request.region());
                Optional<PriceBookAsOfClient.ResolvedAsOfPrice> resolved;
                try {
                    resolved = client.resolveAsOf(new PriceBookAsOfClient.PriceBookAsOfQuery(
                            request.effectiveDate(),
                            request.productExternalId().trim(),
                            currencyCode,
                            requestedRegion,
                            blankToNull(request.unitOfMeasure()),
                            request.priceBookId()));
                } catch (RuntimeException ex) {
                    resolved = Optional.empty();
                }
                if (resolved == null || resolved.isEmpty()) {
                    throw unprocessable(
                            "As-of list price lookup returned no unique match; failing closed with no fallback to contracted price",
                            UNRESOLVED_BASIS);
                }
                PriceBookAsOfClient.ResolvedAsOfPrice asOf = resolved.get();
                if (asOf.listUnit() == null || asOf.listUnit().signum() < 0 || isBlank(asOf.versionId())) {
                    throw unprocessable("As-of list price response is incomplete", UNRESOLVED_BASIS);
                }
                if (asOf.currency() != null && !asOf.currency().trim().equalsIgnoreCase(currencyCode)) {
                    throw unprocessable(
                            "Resolved price book currency '" + asOf.currency()
                                    + "' does not match requested currency '" + currencyCode + "'",
                            PRICEBOOK_CURRENCY_MISMATCH);
                }
                if (requestedRegion != null && asOf.region() != null
                        && !asOf.region().trim().equalsIgnoreCase(requestedRegion)) {
                    throw unprocessable(
                            "Resolved price book region '" + asOf.region()
                                    + "' does not match requested region '" + requestedRegion + "'",
                            PRICEBOOK_REGION_MISMATCH);
                }
                if (Boolean.FALSE.equals(asOf.active())) {
                    throw unprocessable("Resolved price book is not active", PRICEBOOK_INACTIVE);
                }
                if (request.priceBookId() != null && asOf.priceBookId() != null
                        && !request.priceBookId().equals(asOf.priceBookId())) {
                    throw unprocessable("Resolved priceBookId does not match requested priceBookId", UNRESOLVED_BASIS);
                }
                if (asOf.effectiveDate() != null && asOf.effectiveDate().isAfter(request.effectiveDate())) {
                    throw unprocessable("Resolved price book entry is not effective on requested date", UNRESOLVED_BASIS);
                }
                effectiveUnitPrice = unitScale(asOf.listUnit());
                resolvedListUnitPrice = effectiveUnitPrice;
                resolvedPriceBookVersionId = asOf.versionId().trim();
            }
            case OVERRIDE -> {
                if (!Boolean.TRUE.equals(request.legalOverridePermitted())) {
                    throw unprocessable(
                            "OVERRIDE mode requires legalOverridePermitted=true (A9 / OQ-550-6)",
                            OVERRIDE_LEGAL_PERMISSION_REQUIRED);
                }
                if (isBlank(request.overrideActor())
                        || isBlank(request.overrideReasonCode())
                        || isBlank(request.approvalRef())
                        || request.overrideValue() == null) {
                    throw unprocessable(
                            "OVERRIDE mode requires all V14 fields: overrideActor, overrideReasonCode, overrideValue, and approvalRef",
                            OVERRIDE_V14_FIELDS_REQUIRED);
                }
                if (request.overrideValue().signum() < 0) {
                    if (chargeType == ChargeType.ONE_TIME) {
                        throw unprocessable("Negative ONE_TIME overrideValue is forbidden (OQ-550-12)",
                                NEGATIVE_ONE_TIME_FORBIDDEN);
                    }
                    throw unprocessable("overrideValue must be >= 0", OVERRIDE_V14_FIELDS_REQUIRED);
                }
                verifyApprovalReferenceFailClosed(
                        request.approvalRef().trim(),
                        tenantId,
                        blankToNull(request.quoteId()),
                        request.revision(),
                        blankToNull(request.pricingDigest()));
                effectiveUnitPrice = unitScale(request.overrideValue());
                overrideEvidence = new OverrideEvidence(
                        request.overrideActor().trim(),
                        request.overrideReasonCode().trim(),
                        effectiveUnitPrice,
                        request.approvalRef().trim());
            }
            default -> throw unprocessable("Unsupported price mode", INVALID_AMENDMENT_PRICE_INPUT);
        }

        // Accepted day-stub proration & DRG-1031 A5 inclusive-day opening stub (single calculation, no 6-place rounding drift)
        BigDecimal zeroMoney = money(BigDecimal.ZERO, currencyCode);
        Integer remainingDays = request.remainingDays();
        Integer billingPeriodDays = request.billingPeriodDays();
        BigDecimal prorationFactor;
        BigDecimal rawExtended;
        Integer openingStubDays = null;
        BigDecimal openingStubAmount = null;
        BigDecimal followingPeriodsAmount = null;

        if (request.billingPeriodStartDate() != null || request.billingPeriodEndDate() != null) {
            if (request.billingPeriodStartDate() == null
                    || request.billingPeriodEndDate() == null
                    || request.effectiveDate() == null) {
                throw unprocessable(
                        "effectiveDate, billingPeriodStartDate, and billingPeriodEndDate are all required for opening stub calculation",
                        INVALID_AMENDMENT_PRICE_INPUT);
            }
            LocalDate periodStart = request.billingPeriodStartDate();
            LocalDate periodEnd = request.billingPeriodEndDate();
            LocalDate effDate = request.effectiveDate();
            if (periodEnd.isBefore(periodStart) || effDate.isBefore(periodStart) || effDate.isAfter(periodEnd)) {
                throw unprocessable(
                        "effectiveDate must fall within inclusive [billingPeriodStartDate, billingPeriodEndDate]",
                        INVALID_AMENDMENT_PRICE_INPUT);
            }
            int fullPeriodDays = Math.toIntExact(ChronoUnit.DAYS.between(periodStart, periodEnd) + 1);
            int followingPeriods = request.fullFollowingPeriods() == null ? 0 : request.fullFollowingPeriods();
            if (followingPeriods < 0) {
                throw unprocessable("fullFollowingPeriods must be >= 0", INVALID_AMENDMENT_PRICE_INPUT);
            }
            BigDecimal periodFullAmount = effectiveUnitPrice.multiply(quantity, MathContext.DECIMAL128);
            if (effDate.equals(periodStart)) {
                openingStubDays = 0;
                openingStubAmount = zeroMoney;
                remainingDays = fullPeriodDays;
                billingPeriodDays = fullPeriodDays;
                prorationFactor = FULL_PRORATION;
                BigDecimal currentPeriodMoney = money(periodFullAmount, currencyCode);
                followingPeriodsAmount = money(
                        periodFullAmount.multiply(BigDecimal.valueOf(followingPeriods), MathContext.DECIMAL128),
                        currencyCode);
                rawExtended = money(currentPeriodMoney.add(followingPeriodsAmount), currencyCode);
            } else {
                int inclusiveStubDays = Math.toIntExact(ChronoUnit.DAYS.between(effDate, periodEnd) + 1);
                openingStubDays = inclusiveStubDays;
                remainingDays = inclusiveStubDays;
                billingPeriodDays = fullPeriodDays;
                prorationFactor = computeProrationFactor(inclusiveStubDays, fullPeriodDays);
                // Single high-precision calculation: (monthly * inclusiveStubDays) / fullPeriodDays, rounded once!
                openingStubAmount = money(
                        periodFullAmount
                                .multiply(BigDecimal.valueOf(inclusiveStubDays), MathContext.DECIMAL128)
                                .divide(BigDecimal.valueOf(fullPeriodDays), MathContext.DECIMAL128),
                        currencyCode);
                followingPeriodsAmount = money(
                        periodFullAmount.multiply(BigDecimal.valueOf(followingPeriods), MathContext.DECIMAL128),
                        currencyCode);
                rawExtended = money(openingStubAmount.add(followingPeriodsAmount), currencyCode);
            }
        } else {
            prorationFactor = computeProrationFactor(remainingDays, billingPeriodDays);
            BigDecimal fullPeriodAmount = effectiveUnitPrice.multiply(quantity, MathContext.DECIMAL128);
            if (remainingDays != null && billingPeriodDays != null) {
                rawExtended = money(
                        fullPeriodAmount
                                .multiply(BigDecimal.valueOf(remainingDays), MathContext.DECIMAL128)
                                .divide(BigDecimal.valueOf(billingPeriodDays), MathContext.DECIMAL128),
                        currencyCode);
            } else {
                rawExtended = money(fullPeriodAmount, currencyCode);
            }
        }

        if (chargeType == ChargeType.ONE_TIME && rawExtended.signum() < 0) {
            throw unprocessable("Negative ONE_TIME charge amount is forbidden (OQ-550-12)",
                    NEGATIVE_ONE_TIME_FORBIDDEN);
        }

        BigDecimal terminationFeeAmount = resolveTerminationFee(
                terminationFeePolicy, request.explicitTerminationFee(), currencyCode);

        BigDecimal grossAmount;
        BigDecimal creditAmount;
        BigDecimal netAmount;
        if (rawExtended.signum() < 0) {
            grossAmount = zeroMoney;
            if (creditPolicy == CreditPolicy.NO_CREDIT) {
                creditAmount = zeroMoney;
                netAmount = money(terminationFeeAmount, currencyCode);
            } else {
                creditAmount = rawExtended.abs();
                netAmount = money(rawExtended.add(terminationFeeAmount), currencyCode);
            }
        } else {
            grossAmount = rawExtended;
            creditAmount = zeroMoney;
            netAmount = money(grossAmount.add(terminationFeeAmount), currencyCode);
        }

        BigDecimal recurringRunRate = resolveRecurringRunRate(
                chargeType, request.postAmendmentQuantity(), quantity, effectiveUnitPrice, currencyCode, zeroMoney);

        String traceDigest = computeDigest(
                currencyCode, mode, chargeType, creditPolicy, terminationFeePolicy,
                quantity, effectiveUnitPrice, resolvedPriceBookVersionId, resolvedListUnitPrice,
                remainingDays, billingPeriodDays, prorationFactor,
                grossAmount, creditAmount, terminationFeeAmount, netAmount, overrideEvidence);

        return new AmendmentPricePolicyResponse(
                currencyCode,
                mode,
                chargeType,
                creditPolicy,
                terminationFeePolicy,
                quantity,
                effectiveUnitPrice,
                resolvedPriceBookVersionId,
                resolvedListUnitPrice,
                remainingDays,
                billingPeriodDays,
                prorationFactor,
                grossAmount,
                creditAmount,
                terminationFeeAmount,
                netAmount,
                overrideEvidence,
                traceDigest,
                recurringRunRate,
                creditAmount,
                netAmount,
                openingStubDays,
                openingStubAmount,
                followingPeriodsAmount
        );
    }

    private static BigDecimal computeProrationFactor(Integer remainingDays, Integer billingPeriodDays) {
        if (remainingDays == null && billingPeriodDays == null) {
            return FULL_PRORATION;
        }
        if (remainingDays == null || billingPeriodDays == null) {
            throw unprocessable("remainingDays and billingPeriodDays must both be supplied together",
                    INVALID_AMENDMENT_PRICE_INPUT);
        }
        if (billingPeriodDays <= 0 || remainingDays < 0 || remainingDays > billingPeriodDays) {
            throw unprocessable("Invalid day-stub proration bounds (0 <= remainingDays <= billingPeriodDays, period > 0)",
                    INVALID_AMENDMENT_PRICE_INPUT);
        }
        return BigDecimal.valueOf(remainingDays)
                .divide(BigDecimal.valueOf(billingPeriodDays), 6, RoundingMode.HALF_UP);
    }

    private BigDecimal resolveRecurringRunRate(
            ChargeType chargeType,
            BigDecimal postAmendmentQuantity,
            BigDecimal deltaQuantity,
            BigDecimal effectiveUnitPrice,
            String currencyCode,
            BigDecimal zeroMoney) {
        if (chargeType != ChargeType.RECURRING) {
            return zeroMoney;
        }
        if (postAmendmentQuantity != null) {
            if (postAmendmentQuantity.signum() < 0) {
                throw unprocessable("postAmendmentQuantity must be >= 0", INVALID_AMENDMENT_PRICE_INPUT);
            }
            return money(effectiveUnitPrice.multiply(postAmendmentQuantity, MathContext.DECIMAL128), currencyCode);
        }
        if (deltaQuantity.signum() >= 0) {
            return money(effectiveUnitPrice.multiply(deltaQuantity, MathContext.DECIMAL128), currencyCode);
        }
        return zeroMoney;
    }

    private void verifyApprovalReferenceFailClosed(
            String approvalRef,
            String tenantId,
            String quoteId,
            Integer revision,
            String pricingDigest) {
        ApprovalRefVerifier verifier = approvalRefVerifier == null ? null : approvalRefVerifier.getIfAvailable();
        if (verifier == null) {
            throw unprocessable(
                    "OVERRIDE mode requires an active approval reference verifier; failing closed",
                    APPROVAL_VERIFIER_UNAVAILABLE);
        }
        if (isBlank(tenantId)) {
            throw unprocessable(
                    "Verified tenant identity is required to validate OVERRIDE approvalRef",
                    OVERRIDE_APPROVAL_TENANT_REQUIRED);
        }
        String normalizedTenant = tenantId.trim();
        boolean hasBinding = quoteId != null || revision != null || pricingDigest != null;
        ApprovalRefVerificationResult result;
        try {
            result = hasBinding
                    ? verifier.verify(approvalRef, normalizedTenant, quoteId, revision, pricingDigest)
                    : verifier.verify(approvalRef, normalizedTenant);
        } catch (RuntimeException ex) {
            throw unprocessable(
                    "Approval reference verification failed; refusing OVERRIDE fail-closed",
                    APPROVAL_VERIFIER_UNAVAILABLE);
        }
        if (result == null || result.status() == null) {
            throw unprocessable(
                    "Approval reference verification returned no status; refusing OVERRIDE fail-closed",
                    APPROVAL_VERIFIER_UNAVAILABLE);
        }
        switch (result.status()) {
            case VALID_APPROVED -> {
                if (!result.valid()) {
                    throw unprocessable(
                            "Approval reference verification returned invalid APPROVED state",
                            APPROVAL_VERIFIER_UNAVAILABLE);
                }
                if (result.tenantId() != null && !result.tenantId().trim().equals(normalizedTenant)) {
                    throw unprocessable(
                            "Approval reference belongs to a different tenant",
                            APPROVAL_REF_TENANT_MISMATCH);
                }
                if ((quoteId != null && result.quoteId() != null && !quoteId.equals(result.quoteId().trim()))
                        || (revision != null && result.revision() != null && !revision.equals(result.revision()))
                        || (pricingDigest != null && result.pricingDigest() != null
                                && !pricingDigest.equals(result.pricingDigest().trim()))) {
                    throw unprocessable(
                            "Approval reference '" + approvalRef + "' does not match quote/revision/pricingDigest binding",
                            APPROVAL_REF_BINDING_MISMATCH);
                }
            }
            case NOT_FOUND -> throw unprocessable(
                    "Approval reference '" + approvalRef + "' was not found",
                    APPROVAL_REF_NOT_FOUND);
            case TENANT_MISMATCH -> throw unprocessable(
                    "Approval reference '" + approvalRef + "' does not belong to the caller tenant",
                    APPROVAL_REF_TENANT_MISMATCH);
            case NOT_APPROVED -> throw unprocessable(
                    "Approval reference '" + approvalRef + "' is not in APPROVED status",
                    APPROVAL_REF_NOT_APPROVED);
            case SUPERSEDED -> throw unprocessable(
                    "Approval reference '" + approvalRef + "' has been superseded",
                    APPROVAL_REF_SUPERSEDED);
            case BINDING_MISMATCH -> throw unprocessable(
                    "Approval reference '" + approvalRef + "' does not match quote/revision/pricingDigest binding",
                    APPROVAL_REF_BINDING_MISMATCH);
            case VERIFIER_UNAVAILABLE -> throw unprocessable(
                    "Approval reference verifier is unavailable; refusing OVERRIDE fail-closed",
                    APPROVAL_VERIFIER_UNAVAILABLE);
        }
    }

    private BigDecimal resolveTerminationFee(
            TerminationFeePolicy policy,
            BigDecimal explicitFee,
            String currencyCode) {
        if (policy == TerminationFeePolicy.NO_FEE) {
            return money(BigDecimal.ZERO, currencyCode);
        }
        if (explicitFee == null || explicitFee.signum() < 0) {
            throw unprocessable("EXPLICIT_FEE policy requires explicitTerminationFee >= 0",
                    INVALID_AMENDMENT_PRICE_INPUT);
        }
        return money(explicitFee, currencyCode);
    }

    private static String validateCurrency(String currencyCode) {
        if (currencyCode == null || !currencyCode.trim().matches("^[A-Z]{3}$")) {
            throw unprocessable("currencyCode must be three upper-case letters", INVALID_AMENDMENT_PRICE_INPUT);
        }
        String normalized = currencyCode.trim();
        try {
            CurrencyRounding.fractionDigitsOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw unprocessable(ex.getMessage(), INVALID_AMENDMENT_PRICE_INPUT);
        }
        return normalized;
    }

    private static BigDecimal unitScale(BigDecimal value) {
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal money(BigDecimal value, String currencyCode) {
        return currencyRounding.round(value, currencyCode);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static String fmt(BigDecimal value) {
        return value == null ? "null" : value.stripTrailingZeros().toPlainString();
    }

    private static BusinessException unprocessable(String message, String errorCode) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
    }

    private static String computeDigest(
            String currencyCode,
            AmendmentPriceMode mode,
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
            OverrideEvidence overrideEvidence) {
        StringBuilder sb = new StringBuilder(384);
        sb.append("v1|amendment-price")
                .append("|ccy=").append(currencyCode)
                .append("|mode=").append(mode.name())
                .append("|charge=").append(chargeType.name())
                .append("|creditPolicy=").append(creditPolicy.name())
                .append("|termFeePolicy=").append(terminationFeePolicy.name())
                .append("|qty=").append(fmt(quantity))
                .append("|unit=").append(effectiveUnitPrice.toPlainString())
                .append("|pbVer=").append(resolvedPriceBookVersionId == null ? "null" : resolvedPriceBookVersionId)
                .append("|listUnit=").append(resolvedListUnitPrice == null ? "null" : resolvedListUnitPrice.toPlainString())
                .append("|remDays=").append(remainingDays)
                .append("|periodDays=").append(billingPeriodDays)
                .append("|proration=").append(prorationFactor.toPlainString())
                .append("|gross=").append(grossAmount.toPlainString())
                .append("|credit=").append(creditAmount.toPlainString())
                .append("|termFee=").append(terminationFeeAmount.toPlainString())
                .append("|net=").append(netAmount.toPlainString());
        if (overrideEvidence != null) {
            sb.append("|override=")
                    .append(overrideEvidence.overrideActor()).append(':')
                    .append(overrideEvidence.overrideReasonCode()).append(':')
                    .append(overrideEvidence.overrideValue().toPlainString()).append(':')
                    .append(overrideEvidence.approvalRef());
        } else {
            sb.append("|override=null");
        }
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

    private record SingleObjectProvider<T>(T value) implements ObjectProvider<T> {
        @Override
        public T getObject(Object... args) throws BeansException {
            return value;
        }

        @Override
        public T getIfAvailable() throws BeansException {
            return value;
        }

        @Override
        public T getIfUnique() throws BeansException {
            return value;
        }

        @Override
        public T getObject() throws BeansException {
            return value;
        }

        @Override
        public Iterator<T> iterator() {
            return value == null ? List.<T>of().iterator() : List.of(value).iterator();
        }
    }
}
