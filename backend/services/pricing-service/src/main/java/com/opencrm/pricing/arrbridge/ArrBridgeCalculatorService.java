package com.opencrm.pricing.arrbridge;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeComponents;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationRequest;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationResponse;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeLineInput;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeLineResult;
import com.opencrm.pricing.currency.CurrencyRounding;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * DRG-575 deterministic 6-component ARR bridge calculator (0 Flyway, read-only, zero CRM push).
 *
 * <p>Implements Adopted contracts A1–A15 and OQ-575-* rules:
 * <ul>
 *   <li>Refuses mixed-currency line sets without an explicit FX contract ({@code 422 MIXED_CURRENCY_AGGREGATION}).</li>
 *   <li>Excludes {@code ONE_TIME}, {@code CREDIT}, and {@code FEE} lines from ARR annualization ({@code 0.00}).</li>
 *   <li>Price-then-quantity decomposition with {@code HALF_UP} rounding to the currency's ISO 4217 minor units
 *       ({@link CurrencyRounding}: JPY 0, USD 2, KWD 3), residual explicitly
 *       assigned to {@code qtyEffect} so {@code base + priceEffect + qtyEffect + crossSell + conversion + churn == endingArr}.</li>
 *   <li>{@code REPLACE} requires a pinned {@code replacedQuantityMap} entry (else {@code bridge=null}
 *       with {@code REPLACE_QUANTITY_MAP_REQUIRED}).</li>
 *   <li>{@code CONVERSION} anchors arriving SaaS {@code C2-D} recurring delta into {@code conversion}.
 *       A non-anchor recurring line is a retiring source (zero components) unless the caller supplies explicit
 *       {@code continuingRecurring=true} evidence, in which case it keeps its own price and quantity effects
 *       and never changes the anchor's {@code conversion}. It requires all four price/quantity inputs (else
 *       {@code CONTINUING_INPUTS_REQUIRED}), agreeing ARR overrides (else {@code CONTINUING_OVERRIDE_CONFLICT}),
 *       and cannot also be an anchor or a new product, or carry any {@code renewalDisposition} ({@code 422}).</li>
 *   <li>Emits immutable {@code LIST_DISCOUNT_RESET} warning when {@code listDiscountReset=true}.</li>
 *   <li>Invalidates bridge to {@code null} with {@code OVERRIDE_RECOMPUTE_REQUIRED} when an override was
 *       applied after compute.</li>
 *   <li>Always returns {@code crmPushPerformed=false}.</li>
 * </ul>
 */
@Service
public class ArrBridgeCalculatorService {

    public static final String MIXED_CURRENCY_AGGREGATION = "MIXED_CURRENCY_AGGREGATION";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String INVALID_RENEWAL_DISPOSITION = "INVALID_RENEWAL_DISPOSITION";
    public static final String REPLACE_QUANTITY_MAP_REQUIRED = "REPLACE_QUANTITY_MAP_REQUIRED";
    public static final String OVERRIDE_RECOMPUTE_REQUIRED = "OVERRIDE_RECOMPUTE_REQUIRED";
    public static final String LIST_DISCOUNT_RESET_WARNING = "LIST_DISCOUNT_RESET";
    /** A continuing conversion line needs all four price and quantity inputs (zero is valid, absent is not). */
    public static final String CONTINUING_INPUTS_REQUIRED = "CONTINUING_INPUTS_REQUIRED";
    /** A continuing line's ARR overrides disagree with its own price x quantity at the currency's minor unit. */
    public static final String CONTINUING_OVERRIDE_CONFLICT = "CONTINUING_OVERRIDE_CONFLICT";

    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private final Clock clock;

    public ArrBridgeCalculatorService(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public ArrBridgeEvaluationResponse evaluate(ArrBridgeEvaluationRequest request) {
        if (request == null || request.operation() == null || request.lines() == null || request.lines().isEmpty()) {
            throw new BusinessException("operation and at least one line are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        Set<String> currencies = new LinkedHashSet<>();
        if (request.currencyCode() != null && !request.currencyCode().isBlank()) {
            currencies.add(validateCurrency(request.currencyCode()));
        }
        for (ArrBridgeLineInput line : request.lines()) {
            if (line == null || line.lineRef() == null || line.lineRef().isBlank() || line.lineKind() == null) {
                throw new BusinessException("Each line requires lineRef, lineKind, and currencyCode",
                        HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
            }
            currencies.add(validateCurrency(line.currencyCode()));
        }
        if (currencies.size() > 1) {
            throw new BusinessException(
                    "Mixed-currency ARR bridge aggregation is refused without an explicit FX contract: " + currencies,
                    HttpStatus.UNPROCESSABLE_CONTENT, MIXED_CURRENCY_AGGREGATION);
        }
        String resolvedCurrency = currencies.iterator().next();

        List<String> policyVersionIds = request.policyVersionIds() == null
                ? List.of()
                : List.copyOf(request.policyVersionIds());
        Map<String, BigDecimal> replacedQuantityMap = request.replacedQuantityMap() == null
                ? Map.of()
                : request.replacedQuantityMap();
        boolean requestOverrideInvalidated = Boolean.TRUE.equals(request.overrideAppliedAfterCompute());

        List<ArrBridgeLineResult> lineResults = new ArrayList<>(request.lines().size());
        Set<String> allWarnings = new LinkedHashSet<>();
        boolean allComputed = true;
        String firstUncomputedReason = null;

        BigDecimal zero = zero(resolvedCurrency);
        BigDecimal sumBase = zero;
        BigDecimal sumPrice = zero;
        BigDecimal sumQty = zero;
        BigDecimal sumCrossSell = zero;
        BigDecimal sumConversion = zero;
        BigDecimal sumChurn = zero;
        BigDecimal sumEnding = zero;

        for (ArrBridgeLineInput line : request.lines()) {
            ArrBridgeLineResult result = evaluateLine(
                    request.operation(),
                    line,
                    resolvedCurrency,
                    replacedQuantityMap,
                    requestOverrideInvalidated
            );
            lineResults.add(result);
            allWarnings.addAll(result.pricingWarnings());
            if (result.bridge() == null) {
                allComputed = false;
                if (firstUncomputedReason == null) {
                    firstUncomputedReason = result.uncomputedReason();
                }
            } else {
                ArrBridgeComponents c = result.bridge();
                sumBase = sumBase.add(c.base());
                sumPrice = sumPrice.add(c.priceEffect());
                sumQty = sumQty.add(c.qtyEffect());
                sumCrossSell = sumCrossSell.add(c.crossSell());
                sumConversion = sumConversion.add(c.conversion());
                sumChurn = sumChurn.add(c.churn());
                sumEnding = sumEnding.add(c.endingArr());
            }
        }

        ArrBridgeComponents rollup = allComputed
                ? new ArrBridgeComponents(sumBase, sumPrice, sumQty, sumCrossSell, sumConversion, sumChurn, sumEnding)
                : null;

        return new ArrBridgeEvaluationResponse(
                request.operation(),
                resolvedCurrency,
                Instant.now(clock),
                policyVersionIds,
                List.copyOf(lineResults),
                rollup,
                allComputed ? null : firstUncomputedReason,
                List.copyOf(allWarnings),
                false
        );
    }

    private ArrBridgeLineResult evaluateLine(
            ArrBridgeOperation operation,
            ArrBridgeLineInput line,
            String currency,
            Map<String, BigDecimal> replacedQuantityMap,
            boolean requestOverrideInvalidated) {

        BigDecimal zero = zero(currency);
        List<String> warnings = Boolean.TRUE.equals(line.listDiscountReset())
                ? List.of(LIST_DISCOUNT_RESET_WARNING)
                : List.of();

        // A15 / OQ-575-13: override applied after compute invalidates the bridge until recomputed
        if (requestOverrideInvalidated || Boolean.TRUE.equals(line.overrideAppliedAfterCompute())) {
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    null,
                    OVERRIDE_RECOMPUTE_REQUIRED,
                    warnings
            );
        }

        // A8: ONE_TIME, CREDIT, and FEE never annualize into ARR
        if (line.lineKind() != ArrBridgeLineKind.RECURRING) {
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    zeroComponents(currency),
                    null,
                    warnings
            );
        }

        // A5: renewalDisposition is only valid on RENEWAL (or optional NON_RENEW on non-anchor conversion exclusion)
        if (operation == ArrBridgeOperation.AMENDMENT && line.renewalDisposition() != null) {
            throw new BusinessException(
                    "renewalDisposition must be null on AMENDMENT line " + line.lineRef(),
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_RENEWAL_DISPOSITION);
        }

        if (operation == ArrBridgeOperation.CONVERSION) {
            return evaluateConversionLine(line, currency, warnings);
        }

        if (operation == ArrBridgeOperation.RENEWAL && line.renewalDisposition() == RenewalDisposition.NON_RENEW) {
            BigDecimal base = round(priorArr(line), currency);
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    new ArrBridgeComponents(base, zero, zero, zero, zero, base.negate(), zero),
                    null,
                    warnings
            );
        }

        if (operation == ArrBridgeOperation.RENEWAL && line.renewalDisposition() == RenewalDisposition.REPLACE) {
            return evaluateReplaceLine(line, currency, replacedQuantityMap, warnings);
        }

        return evaluateStandardLine(line, currency, warnings);
    }

    /**
     * Recurring {@code RENEW}/{@code AMENDMENT} movement, also used for a {@code CONVERSION} line carrying explicit
     * {@code continuingRecurring} evidence: a new product is cross-sell, otherwise price-then-quantity.
     */
    private ArrBridgeLineResult evaluateStandardLine(
            ArrBridgeLineInput line,
            String currency,
            List<String> warnings) {
        BigDecimal zero = zero(currency);
        // New recurring product -> crossSell (A9 / A11)
        if (Boolean.TRUE.equals(line.newProduct())) {
            BigDecimal ending = round(newArr(line), currency);
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    new ArrBridgeComponents(zero, zero, zero, ending, zero, zero, ending),
                    null,
                    warnings
            );
        }

        // Standard recurring RENEW or AMENDMENT: price-then-quantity with HALF_UP rounding residual in qtyEffect (A10 / OQ-575-12)
        BigDecimal p0 = zeroIfNull(line.priorAnnualizedUnitPrice());
        BigDecimal q0 = zeroIfNull(line.priorQuantity());
        BigDecimal p1 = zeroIfNull(line.newAnnualizedUnitPrice());
        BigDecimal q1 = zeroIfNull(line.newQuantity());

        BigDecimal base = round(p0.multiply(q0), currency);
        BigDecimal ending = round(p1.multiply(q1), currency);
        BigDecimal priceEffect = round(p1.subtract(p0).multiply(q0), currency);
        // Exact reconciliation: qtyEffect = round(p1*(q1-q0), currency) + roundingResidual == ending - base - priceEffect
        BigDecimal qtyEffect = ending.subtract(base).subtract(priceEffect);

        return new ArrBridgeLineResult(
                line.lineRef(),
                line.lineKind(),
                line.renewalDisposition(),
                currency,
                new ArrBridgeComponents(base, priceEffect, qtyEffect, zero, zero, zero, ending),
                null,
                warnings
        );
    }

    private ArrBridgeLineResult evaluateReplaceLine(
            ArrBridgeLineInput line,
            String currency,
            Map<String, BigDecimal> replacedQuantityMap,
            List<String> warnings) {
        BigDecimal mappedPriorQty = replacedQuantityMap.get(line.lineRef());
        if (mappedPriorQty == null || mappedPriorQty.compareTo(BigDecimal.ZERO) <= 0) {
            // A10 / OQ-575-7: missing pinned map -> null bridge with explicit reason, never guessed zero
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    null,
                    REPLACE_QUANTITY_MAP_REQUIRED,
                    warnings
            );
        }

        BigDecimal zero = zero(currency);
        BigDecimal baseRaw = priorArr(line);
        BigDecimal p1 = zeroIfNull(line.newAnnualizedUnitPrice());
        BigDecimal q1 = zeroIfNull(line.newQuantity());
        BigDecimal p0Normalized = baseRaw.divide(mappedPriorQty, MathContext.DECIMAL128);

        BigDecimal base = round(baseRaw, currency);
        BigDecimal ending = round(p1.multiply(q1), currency);
        BigDecimal priceEffect = round(p1.subtract(p0Normalized).multiply(mappedPriorQty), currency);
        BigDecimal qtyEffect = ending.subtract(base).subtract(priceEffect);

        return new ArrBridgeLineResult(
                line.lineRef(),
                line.lineKind(),
                line.renewalDisposition(),
                currency,
                new ArrBridgeComponents(base, priceEffect, qtyEffect, zero, zero, zero, ending),
                null,
                warnings
        );
    }

    private ArrBridgeLineResult evaluateConversionLine(
            ArrBridgeLineInput line,
            String currency,
            List<String> warnings) {
        BigDecimal zero = zero(currency);
        if (Boolean.TRUE.equals(line.conversionAnchor()) && Boolean.TRUE.equals(line.continuingRecurring())) {
            throw new BusinessException(
                    "Conversion line " + line.lineRef() + " cannot be both the anchor and a continuing recurring line",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        if (Boolean.TRUE.equals(line.continuingRecurring()) && Boolean.TRUE.equals(line.newProduct())) {
            throw new BusinessException(
                    "Conversion line " + line.lineRef() + " cannot be both a continuing recurring line and a new product",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        // Brief A5: conversions carry no renewal disposition. Refuse it on a continuing line before NON_RENEW churn or
        // the standard split can run, so it cannot bypass the pinned REPLACE quantity map or report churn.
        if (Boolean.TRUE.equals(line.continuingRecurring()) && line.renewalDisposition() != null) {
            throw new BusinessException(
                    "renewalDisposition must be null on continuing CONVERSION line " + line.lineRef(),
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_RENEWAL_DISPOSITION);
        }
        if (Boolean.TRUE.equals(line.conversionAnchor())) {
            // A6 / C2-D: arriving SaaS line anchors base = prior recurring ARR and conversion = ending - base
            BigDecimal base = round(priorArr(line), currency);
            BigDecimal ending = round(newArr(line), currency);
            BigDecimal conversion = ending.subtract(base);
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    new ArrBridgeComponents(base, zero, zero, zero, conversion, zero, ending),
                    null,
                    warnings
            );
        }
        if (line.renewalDisposition() == RenewalDisposition.NON_RENEW) {
            BigDecimal base = round(priorArr(line), currency);
            return new ArrBridgeLineResult(
                    line.lineRef(),
                    line.lineKind(),
                    line.renewalDisposition(),
                    currency,
                    new ArrBridgeComponents(base, zero, zero, zero, zero, base.negate(), zero),
                    null,
                    warnings
            );
        }
        // Dec 11 A9: a recurring line that continues through the conversion (explicit evidence) keeps its own
        // price and quantity effects; it never moves the anchor's conversion and is never churn or a new sale.
        if (Boolean.TRUE.equals(line.continuingRecurring())) {
            return evaluateContinuingLine(line, currency, warnings);
        }
        // Retiring source perpetual/maintenance lines already accounted for by the C2-D anchor contribute zero (A3 / A6)
        return new ArrBridgeLineResult(
                line.lineRef(),
                line.lineKind(),
                line.renewalDisposition(),
                currency,
                zeroComponents(currency),
                null,
                warnings
        );
    }

    /**
     * A continuing line must be decomposable into price and quantity, so all four inputs are required: a missing
     * value is never defaulted to zero (an explicit zero is a real input). ARR overrides cannot stand in for them
     * and, when supplied, must agree with price x quantity. Otherwise the line is uncomputed and withholds the rollup.
     */
    private ArrBridgeLineResult evaluateContinuingLine(
            ArrBridgeLineInput line,
            String currency,
            List<String> warnings) {
        if (line.priorAnnualizedUnitPrice() == null || line.priorQuantity() == null
                || line.newAnnualizedUnitPrice() == null || line.newQuantity() == null) {
            return uncomputed(line, currency, CONTINUING_INPUTS_REQUIRED, warnings);
        }
        BigDecimal base = round(line.priorAnnualizedUnitPrice().multiply(line.priorQuantity()), currency);
        BigDecimal ending = round(line.newAnnualizedUnitPrice().multiply(line.newQuantity()), currency);
        if ((line.priorRecurringArrOverride() != null
                && round(line.priorRecurringArrOverride(), currency).compareTo(base) != 0)
                || (line.newRecurringArrOverride() != null
                && round(line.newRecurringArrOverride(), currency).compareTo(ending) != 0)) {
            return uncomputed(line, currency, CONTINUING_OVERRIDE_CONFLICT, warnings);
        }
        return evaluateStandardLine(line, currency, warnings);
    }

    private static ArrBridgeLineResult uncomputed(
            ArrBridgeLineInput line, String currency, String reason, List<String> warnings) {
        return new ArrBridgeLineResult(
                line.lineRef(),
                line.lineKind(),
                line.renewalDisposition(),
                currency,
                null,
                reason,
                warnings);
    }

    private static BigDecimal priorArr(ArrBridgeLineInput line) {
        if (line.priorRecurringArrOverride() != null) {
            return line.priorRecurringArrOverride();
        }
        return zeroIfNull(line.priorAnnualizedUnitPrice()).multiply(zeroIfNull(line.priorQuantity()));
    }

    private static BigDecimal newArr(ArrBridgeLineInput line) {
        if (line.newRecurringArrOverride() != null) {
            return line.newRecurringArrOverride();
        }
        return zeroIfNull(line.newAnnualizedUnitPrice()).multiply(zeroIfNull(line.newQuantity()));
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /** ISO 4217 minor units for the currency, HALF_UP. The currency was validated before any line is evaluated. */
    private static BigDecimal round(BigDecimal value, String currency) {
        return CurrencyRounding.round(value, currency, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero(String currency) {
        return round(BigDecimal.ZERO, currency);
    }

    private static ArrBridgeComponents zeroComponents(String currency) {
        BigDecimal zero = zero(currency);
        return new ArrBridgeComponents(zero, zero, zero, zero, zero, zero, zero);
    }

    private static String validateCurrency(String currency) {
        if (currency == null || !CURRENCY_PATTERN.matcher(currency.trim()).matches()) {
            throw new BusinessException("currencyCode must be three upper-case ISO letters",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        String code = currency.trim();
        try {
            CurrencyRounding.fractionDigitsOf(code);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("currencyCode is not an ISO 4217 currency with a minor unit: " + code,
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        return code;
    }
}
