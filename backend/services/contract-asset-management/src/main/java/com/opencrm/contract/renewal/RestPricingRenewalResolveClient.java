package com.opencrm.contract.renewal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.client.OutboundAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * ADR-016 authenticated REST client calling {@code pricing-service}
 * {@code POST /internal/v1/pricing/renewals/resolve} (DRG-567 / L6-R03).
 *
 * <p>Attaches {@link OutboundAuth#serviceToken()} per ADR-016 Decision 5 for {@code /internal/**}
 * invocations. Requires a configured base URL and {@link OutboundAuth} on the production path with
 * zero silent local fallback.</p>
 */
@Component
public class RestPricingRenewalResolveClient implements PricingRenewalResolveClient {

    private static final Logger log = LoggerFactory.getLogger(RestPricingRenewalResolveClient.class);

    static final String RESOLVE_PATH = "/internal/v1/pricing/renewals/resolve";
    static final String CONTRACTED_NET_PIN = "CONTRACTED_NET_PIN";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);
    private static final int UNIT_SCALE = 4;
    private static final int AMOUNT_SCALE = 2;
    private static final int MIN_TERM_MONTHS = 1;
    private static final int MAX_TERM_MONTHS = 120;
    private static final BigDecimal ZERO_PCT = new BigDecimal("0.0000");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public RestPricingRenewalResolveClient(
            @Value("${opencrm.services.pricing.url:http://localhost:8082}") String baseUrl,
            OutboundAuth outboundAuth) {
        this.objectMapper = createObjectMapper();
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("opencrm.services.pricing.url must be configured");
        }
        Objects.requireNonNull(outboundAuth, "outboundAuth is required for /internal/v1/pricing/renewals/resolve");
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        requestFactory.setReadTimeout((int) READ_TIMEOUT.toMillis());

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(requestFactory)
                .requestInterceptor(outboundAuth.serviceToken())
                .build();
    }

    private RestPricingRenewalResolveClient(RestClient restClient) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.objectMapper = createObjectMapper();
    }

    static RestPricingRenewalResolveClient forRestClient(RestClient restClient) {
        return new RestPricingRenewalResolveClient(restClient);
    }

    @Override
    public RenewalUpliftDecision resolve(
            String currency,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            int termMonths,
            LocalDate effectiveOn,
            List<RenewalPolicyRung> rungs,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit,
            String productExternalId) {
        List<RenewalPolicyRung> activeRungs = filterActiveRungs(rungs, effectiveOn);
        WireResolvePayload payload = buildWirePayload(
                currency, exitNetUnit, quantity, termMonths, effectiveOn, activeRungs,
                upliftAlreadyApplied, priorListUnit, productExternalId);

        String requestJson;
        try {
            requestJson = objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            log.warn("Failed to serialize pricing renewal resolve payload: {}", ex.getMessage());
            throw new BusinessException(
                    "Failed to serialize pricing renewal request",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_RENEWAL_REQUEST");
        }

        String rawBody;
        try {
            rawBody = restClient.post()
                    .uri(RESOLVE_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(requestJson)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            log.warn("Pricing renewal resolver transport failure: {}", ex.getMessage());
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        } catch (RestClientException ex) {
            log.warn("Pricing renewal resolver HTTP client failure: {}", ex.getMessage());
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        return parseDecision(rawBody, exitNetUnit, quantity, billingPeriodsPerYear, activeRungs);
    }

    private RenewalUpliftDecision parseDecision(
            String rawBody,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            List<RenewalPolicyRung> activeRungs) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            log.warn("Failed to parse pricing renewal resolve response: {}", ex.getMessage());
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        if (root.has("success") && !root.path("success").asBoolean(false)) {
            String errorCode = textOrNull(root, "errorCode");
            String message = textOrNull(root, "message");
            if (isUnprocessableCode(errorCode)) {
                throw new BusinessException(
                        message != null ? message : "Renewal price resolution rejected: " + errorCode,
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        errorCode);
            }
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        JsonNode res = root.path("data").path("resolution");
        if (res.isMissingNode() || res.isNull() || !res.isObject()) {
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        String outcome = textOrNull(res, "resolution");
        if ("PRICE_PROTECTION_CONFLICT".equals(outcome)) {
            throw new BusinessException(
                    "Renewal price protection conflict",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "PRICE_PROTECTION_CONFLICT");
        }
        if ("UNRESOLVED_RENEWAL_MODE".equals(outcome)
                || "UNRESOLVED_UPLIFT".equals(outcome)
                || "UNRESOLVED_BASIS".equals(outcome)
                || "MODE_OUT_OF_SLICE".equals(outcome)) {
            throw new BusinessException(
                    "Renewal price is unresolved: " + outcome,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    outcome);
        }

        JsonNode modeNode = res.path("mode");
        String upliftMode = textOrNull(modeNode, "value");
        boolean startFromScratch = "START_FROM_SCRATCH".equals(outcome)
                || res.path("startFromScratch").asBoolean(false)
                || RenewalUpliftCalculator.MODE_START_FROM_SCRATCH.equals(upliftMode);

        if (!"PRICED".equals(outcome) && !startFromScratch) {
            throw new BusinessException(
                    "Pricing renewal resolver unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRICING_UNAVAILABLE");
        }

        if (upliftMode == null && startFromScratch) {
            upliftMode = RenewalUpliftCalculator.MODE_START_FROM_SCRATCH;
        }
        String modeSource = textOrNull(modeNode, "rung");
        if (modeSource == null) {
            modeSource = RenewalUpliftCalculator.PRECEDENCE_DEFAULT;
        }
        String modeSourceId = textOrNull(modeNode, "sourceId");

        RenewalPolicyRung primaryRung = findPrimaryRung(activeRungs, modeSource, modeSourceId);
        UUID renewalPolicyId = primaryRung != null && primaryRung.sourceId() != null
                ? primaryRung.sourceId()
                : tryParseUuid(modeSourceId);
        Integer renewalPolicyVersion = primaryRung != null ? primaryRung.policyVersion() : null;

        String upliftBasis = textOrNull(res.path("basis"), "value");
        if (upliftBasis == null) {
            upliftBasis = startFromScratch
                    ? RenewalUpliftCalculator.BASIS_CURRENT_LIST
                    : RenewalUpliftCalculator.BASIS_CONTRACTED_NET;
        }

        String priceAsOf = textOrNull(res.path("priceAsOf"), "value");
        if (priceAsOf == null) {
            priceAsOf = RenewalUpliftCalculator.PRICE_AS_OF_EFFECTIVE_DATE;
        }

        boolean priceLocked = res.path("priceLocked").asBoolean(false);
        boolean alreadyApplied = res.path("upliftAlreadyApplied").asBoolean(false);

        BigDecimal multiplier = quantity.multiply(BigDecimal.valueOf(billingPeriodsPerYear));
        BigDecimal priorArr = exitNetUnit.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);

        BigDecimal resolvedUnitPrice;
        BigDecimal upliftedArr;
        if (startFromScratch) {
            resolvedUnitPrice = null;
            upliftedArr = priorArr;
        } else {
            BigDecimal rawUnit = decimalOrNull(res, "unitPrice");
            if (rawUnit == null) {
                throw new BusinessException(
                        "Pricing renewal resolver unavailable",
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "PRICING_UNAVAILABLE");
            }
            resolvedUnitPrice = rawUnit.setScale(UNIT_SCALE, RoundingMode.HALF_UP);
            upliftedArr = resolvedUnitPrice.multiply(multiplier).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        }

        JsonNode overrideNode = res.path("overrideUnitAmount");
        boolean overrideWon = !startFromScratch && !priceLocked && !alreadyApplied
                && !RenewalUpliftCalculator.MODE_SAME.equals(upliftMode)
                && decimalOrNull(overrideNode, "value") != null;

        JsonNode pctNode = res.path("percentPoints");
        BigDecimal rawPct = decimalOrNull(pctNode, "value");
        String upliftPctSource = textOrNull(pctNode, "rung");
        BigDecimal appliedPercentPoints;
        if (overrideWon) {
            appliedPercentPoints = null;
            upliftPctSource = null;
        } else if (startFromScratch || priceLocked || alreadyApplied || RenewalUpliftCalculator.MODE_SAME.equals(upliftMode)) {
            appliedPercentPoints = ZERO_PCT;
            if (startFromScratch || priceLocked || alreadyApplied) {
                upliftPctSource = null;
            }
        } else if (rawPct != null) {
            appliedPercentPoints = rawPct.setScale(UNIT_SCALE, RoundingMode.HALF_UP);
        } else if (exitNetUnit.signum() > 0 && resolvedUnitPrice != null) {
            appliedPercentPoints = resolvedUnitPrice.subtract(exitNetUnit)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(exitNetUnit, UNIT_SCALE, RoundingMode.HALF_UP);
        } else {
            appliedPercentPoints = ZERO_PCT;
        }

        boolean capApplied = isBoundApplied(res.get("capApplied"));
        boolean floorApplied = isBoundApplied(res.get("floorApplied"));

        BigDecimal normalizedCap = extractNormalizedBound(res.get("capBound"));
        if (normalizedCap == null && capApplied) {
            normalizedCap = extractNormalizedBound(res.get("capApplied"));
        }
        BigDecimal normalizedFloor = extractNormalizedBound(res.get("floorBound"));
        if (normalizedFloor == null && floorApplied) {
            normalizedFloor = extractNormalizedBound(res.get("floorApplied"));
        }

        String capSource = resolveCapSource(res, exitNetUnit, normalizedCap);
        String floorSource = resolveFloorSource(res, exitNetUnit, normalizedFloor);

        return new RenewalUpliftDecision(
                priorArr,
                upliftedArr,
                resolvedUnitPrice,
                upliftMode,
                appliedPercentPoints,
                upliftBasis,
                modeSource,
                capApplied,
                floorApplied,
                renewalPolicyId,
                renewalPolicyVersion,
                priceAsOf,
                modeSource,
                upliftPctSource,
                capSource,
                floorSource,
                normalizedCap,
                normalizedFloor,
                startFromScratch);
    }

    private BusinessException mapHttpError(RestClientResponseException ex) {
        int statusCode = ex.getStatusCode().value();
        String responseBody = ex.getResponseBodyAsString();
        String errorCode = null;
        String message = null;
        if (responseBody != null && !responseBody.isBlank()) {
            try {
                JsonNode errNode = objectMapper.readTree(responseBody);
                errorCode = textOrNull(errNode, "errorCode");
                message = textOrNull(errNode, "message");
                if (errorCode == null) {
                    errorCode = textOrNull(errNode.path("data").path("resolution"), "resolution");
                }
            } catch (Exception ignored) {
                // Non-JSON error response; fall through to status-based mapping below.
            }
        }

        if (statusCode == HttpStatus.UNPROCESSABLE_CONTENT.value()) {
            String resolvedCode = (errorCode != null && !errorCode.isBlank())
                    ? errorCode
                    : "UNRESOLVED_RENEWAL_MODE";
            String resolvedMessage = (message != null && !message.isBlank())
                    ? message
                    : "Renewal price resolution rejected: " + resolvedCode;
            return new BusinessException(resolvedMessage, HttpStatus.UNPROCESSABLE_CONTENT, resolvedCode);
        }
        if (statusCode == HttpStatus.BAD_REQUEST.value()) {
            String resolvedCode = (errorCode != null && !errorCode.isBlank())
                    ? errorCode
                    : "INVALID_RENEWAL_REQUEST";
            String resolvedMessage = (message != null && !message.isBlank())
                    ? message
                    : "Invalid renewal resolution request";
            return new BusinessException(resolvedMessage, HttpStatus.BAD_REQUEST, resolvedCode);
        }

        log.warn("Pricing renewal resolver returned HTTP {}: {}", statusCode, ex.getMessage());
        return new BusinessException(
                "Pricing renewal resolver unavailable",
                HttpStatus.SERVICE_UNAVAILABLE,
                "PRICING_UNAVAILABLE");
    }

    private static WireResolvePayload buildWirePayload(
            String currency,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int termMonths,
            LocalDate effectiveOn,
            List<RenewalPolicyRung> activeRungs,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit,
            String productExternalId) {
        String resolvedCurrency = normalizeCurrency(currency);
        int clampedTerm = Math.min(MAX_TERM_MONTHS, Math.max(MIN_TERM_MONTHS, termMonths));
        // Never inject wall-clock dates when effectiveOn is null: leave pin dates null so
        // pricing-service enforces fail-closed 422 UNRESOLVED_BASIS on dated or locked rungs.
        WirePins pins = new WirePins(
                effectiveOn, CONTRACTED_NET_PIN,
                effectiveOn, CONTRACTED_NET_PIN,
                effectiveOn, CONTRACTED_NET_PIN);

        List<WireRung> wireRungs = new ArrayList<>(activeRungs.size());
        for (RenewalPolicyRung rung : activeRungs) {
            wireRungs.add(toWireRung(rung));
        }

        String sku = productExternalId == null || productExternalId.isBlank() ? null : productExternalId.trim();
        return new WireResolvePayload(
                resolvedCurrency,
                exitNetUnit,
                quantity,
                clampedTerm,
                pins,
                wireRungs,
                sku,
                effectiveOn,
                upliftAlreadyApplied,
                priorListUnit);
    }

    private static WireRung toWireRung(RenewalPolicyRung rung) {
        String kind = rung.level().trim().toUpperCase(Locale.ROOT);
        String sourceId = rung.sourceId() != null ? rung.sourceId().toString() : "rung-" + kind;

        if (RenewalUpliftCalculator.PRECEDENCE_RULES.equals(kind)) {
            return new WireRung(
                    kind,
                    sourceId,
                    null,
                    null,
                    rung.upliftPercentPoints(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    rung.retentionMarker(),
                    null,
                    null,
                    rung.effectiveFrom(),
                    rung.effectiveTo());
        }

        return new WireRung(
                kind,
                sourceId,
                normalizeUpper(rung.mode()),
                normalizeBasis(rung.basis()),
                rung.upliftPercentPoints(),
                rung.maxIncreasePct(),
                rung.notAboveList(),
                rung.notBelowExitNet(),
                rung.minIncreasePct(),
                rung.minUnitAmount(),
                normalizeUpper(rung.priceAsOf()),
                null,
                rung.overrideUnitAmount(),
                rung.priceLockUntil(),
                rung.effectiveFrom(),
                rung.effectiveTo());
    }

    private static List<RenewalPolicyRung> filterActiveRungs(List<RenewalPolicyRung> rungs, LocalDate effectiveOn) {
        if (rungs == null || rungs.isEmpty()) {
            return List.of();
        }
        List<RenewalPolicyRung> active = new ArrayList<>(rungs.size());
        for (RenewalPolicyRung rung : rungs) {
            if (rung != null && rung.isEffectiveOn(effectiveOn)) {
                active.add(rung);
            }
        }
        return active;
    }

    private static RenewalPolicyRung findPrimaryRung(
            List<RenewalPolicyRung> activeRungs,
            String modeSource,
            String modeSourceId) {
        if (modeSourceId != null && !modeSourceId.startsWith("rung-")) {
            for (RenewalPolicyRung rung : activeRungs) {
                if (rung.sourceId() != null && modeSourceId.equals(rung.sourceId().toString())) {
                    return rung;
                }
            }
            return null;
        }
        if (modeSource != null) {
            for (RenewalPolicyRung rung : activeRungs) {
                if (modeSource.equalsIgnoreCase(rung.level().trim())) {
                    return rung;
                }
            }
        }
        return null;
    }

    private static String resolveCapSource(JsonNode res, BigDecimal exitNetUnit, BigDecimal normalizedCap) {
        if (normalizedCap == null) {
            return null;
        }
        JsonNode maxIncNode = res.path("maxIncreasePct");
        String maxIncRung = textOrNull(maxIncNode, "rung");
        BigDecimal maxIncVal = decimalOrNull(maxIncNode, "value");

        JsonNode notAboveNode = res.path("notAboveList");
        String notAboveRung = textOrNull(notAboveNode, "rung");
        boolean notAboveEnabled = notAboveNode.path("value").asBoolean(false);

        if (maxIncVal != null && maxIncRung != null && exitNetUnit != null) {
            BigDecimal maxIncCap = exitNetUnit.multiply(BigDecimal.ONE.add(maxIncVal.movePointLeft(2)))
                    .setScale(UNIT_SCALE, RoundingMode.FLOOR);
            if (maxIncCap.compareTo(normalizedCap) == 0) {
                return maxIncRung;
            }
            if (notAboveEnabled && notAboveRung != null && normalizedCap.compareTo(maxIncCap) < 0) {
                return notAboveRung;
            }
        }
        if (notAboveEnabled && notAboveRung != null) {
            return notAboveRung;
        }
        if (maxIncRung != null) {
            return maxIncRung;
        }
        return notAboveRung;
    }

    private static String resolveFloorSource(JsonNode res, BigDecimal exitNetUnit, BigDecimal normalizedFloor) {
        if (normalizedFloor == null) {
            return null;
        }
        JsonNode minUnitNode = res.path("minUnitAmount");
        String minUnitRung = textOrNull(minUnitNode, "rung");
        BigDecimal minUnitVal = decimalOrNull(minUnitNode, "value");
        if (minUnitVal != null && minUnitRung != null
                && minUnitVal.setScale(UNIT_SCALE, RoundingMode.CEILING).compareTo(normalizedFloor) == 0) {
            return minUnitRung;
        }

        JsonNode minIncNode = res.path("minIncreasePct");
        String minIncRung = textOrNull(minIncNode, "rung");
        BigDecimal minIncVal = decimalOrNull(minIncNode, "value");
        if (minIncVal != null && minIncRung != null && exitNetUnit != null) {
            BigDecimal pctFloor = exitNetUnit.multiply(BigDecimal.ONE.add(minIncVal.movePointLeft(2)))
                    .setScale(UNIT_SCALE, RoundingMode.CEILING);
            if (pctFloor.compareTo(normalizedFloor) == 0) {
                return minIncRung;
            }
        }

        JsonNode notBelowNode = res.path("notBelowExitNet");
        String notBelowRung = textOrNull(notBelowNode, "rung");
        boolean notBelowDisabled = notBelowNode.has("value") && !notBelowNode.path("value").isNull()
                && !notBelowNode.path("value").asBoolean(true);
        if (!notBelowDisabled && exitNetUnit != null
                && exitNetUnit.setScale(UNIT_SCALE, RoundingMode.CEILING).compareTo(normalizedFloor) == 0) {
            return notBelowRung != null ? notBelowRung : RenewalUpliftCalculator.PRECEDENCE_DEFAULT;
        }

        if (minUnitRung != null) {
            return minUnitRung;
        }
        if (minIncRung != null) {
            return minIncRung;
        }
        if (notBelowRung != null) {
            return notBelowRung;
        }
        return RenewalUpliftCalculator.PRECEDENCE_DEFAULT;
    }

    private static boolean isBoundApplied(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        return node.isObject();
    }

    private static BigDecimal extractNormalizedBound(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue().setScale(UNIT_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal normalized = decimalOrNull(node, "normalized");
        return normalized == null ? null : normalized.setScale(UNIT_SCALE, RoundingMode.HALF_UP);
    }

    private static boolean isUnprocessableCode(String errorCode) {
        return "PRICE_PROTECTION_CONFLICT".equals(errorCode)
                || "UNRESOLVED_RENEWAL_MODE".equals(errorCode)
                || "UNRESOLVED_UPLIFT".equals(errorCode)
                || "UNRESOLVED_BASIS".equals(errorCode)
                || "MODE_OUT_OF_SLICE".equals(errorCode);
    }

    private static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return "USD";
        }
        String trimmed = currency.trim().toUpperCase(Locale.ROOT);
        return trimmed.matches("[A-Z]{3}") ? trimmed : "USD";
    }

    private static String normalizeUpper(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeBasis(String rawBasis) {
        String normalized = normalizeUpper(rawBasis);
        if (normalized == null) {
            return null;
        }
        return RenewalUpliftCalculator.BASIS_EXIT_NET.equals(normalized)
                ? RenewalUpliftCalculator.BASIS_CONTRACTED_NET
                : normalized;
    }

    private static String textOrNull(JsonNode parent, String field) {
        if (parent == null || parent.isMissingNode() || parent.isNull()) {
            return null;
        }
        JsonNode child = parent.get(field);
        if (child == null || child.isNull() || child.isMissingNode()) {
            return null;
        }
        String text = child.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static BigDecimal decimalOrNull(JsonNode parent, String field) {
        if (parent == null || parent.isMissingNode() || parent.isNull()) {
            return null;
        }
        JsonNode child = parent.get(field);
        if (child == null || child.isNull() || child.isMissingNode()) {
            return null;
        }
        if (child.isNumber()) {
            return child.decimalValue();
        }
        String text = child.asText();
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static UUID tryParseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static ObjectMapper createObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.findAndRegisterModules();
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record WireResolvePayload(
            String currency,
            BigDecimal exitNet,
            BigDecimal quantity,
            Integer termMonths,
            WirePins pins,
            List<WireRung> rungs,
            String productExternalId,
            LocalDate effectiveOn,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record WirePins(
            LocalDate actionDate,
            String actionPriceBookVersionId,
            LocalDate effectiveDate,
            String effectivePriceBookVersionId,
            LocalDate lineStart,
            String lineStartPriceBookVersionId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record WireRung(
            String kind,
            String sourceId,
            String mode,
            String basis,
            BigDecimal upliftPercentPoints,
            BigDecimal maxIncreasePct,
            Boolean notAboveList,
            Boolean notBelowExitNet,
            BigDecimal minIncreasePct,
            BigDecimal minUnitAmount,
            String priceAsOf,
            String retentionMarker,
            BigDecimal overrideUnitAmount,
            LocalDate priceLockUntil,
            LocalDate effectiveFrom,
            LocalDate effectiveTo) {
    }
}
