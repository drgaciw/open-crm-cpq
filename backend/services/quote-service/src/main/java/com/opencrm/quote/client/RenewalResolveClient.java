package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * HTTP client for pricing-service {@code POST /internal/v1/pricing/renewals/resolve} (DRG-567).
 *
 * <p>Reuses the existing service-token {@code poolPricingRestClient} bean (ADR-016 internal service identity)
 * and parses the response from {@code String} using Jackson 2 {@link ObjectMapper}.
 * Never transmits a {@code tenantId} field on the wire.
 */
@Component
public class RenewalResolveClient {

    public static final String PATH = "/internal/v1/pricing/renewals/resolve";
    public static final String PRICE_PROTECTION_CONFLICT = "PRICE_PROTECTION_CONFLICT";

    private static final TypeReference<ApiResponse<RenewalResolveResponseDto>> RESPONSE_TYPE =
            new TypeReference<>() {};

    private final RestClient rest;
    private final ObjectMapper json;

    @Autowired
    public RenewalResolveClient(@Qualifier("poolPricingRestClient") RestClient rest) {
        this.rest = Objects.requireNonNull(rest, "rest is required");
        this.json = new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** Creates an isolated client bound to {@code rest} for unit/MockRestServiceServer tests. */
    public static RenewalResolveClient forRestClient(RestClient rest) {
        return new RenewalResolveClient(rest);
    }

    public RenewalResolveResponseDto resolve(RenewalResolveRequestDto request) {
        if (request == null) {
            throw new BusinessException(
                    "Renewal resolve request is required",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_RENEWAL_REQUEST");
        }
        try {
            String payload = json.writeValueAsString(request);
            if (payload.contains("\"tenantId\"")) {
                throw new BusinessException(
                        "Renewal resolve client must not send tenantId",
                        HttpStatus.BAD_REQUEST,
                        "TENANT_OVERRIDE");
            }
            String raw = rest.post()
                    .uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                throw failed();
            }
            ApiResponse<RenewalResolveResponseDto> response = json.readValue(raw, RESPONSE_TYPE);
            if (response == null) {
                throw failed();
            }
            if (!response.isSuccess()) {
                String code = hasText(response.getErrorCode()) ? response.getErrorCode() : "PRICING_RENEWAL_RESOLVE_FAILED";
                String message = hasText(response.getMessage()) ? response.getMessage() : "Renewal pricing refused";
                throw new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, code);
            }
            RenewalResolveResponseDto data = response.getData();
            if (data == null || data.resolution() == null) {
                throw failed();
            }
            String outcome = data.resolution().resolution();
            if (PRICE_PROTECTION_CONFLICT.equals(outcome)) {
                throw new BusinessException(
                        "Renewal price protection conflict",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        PRICE_PROTECTION_CONFLICT);
            }
            if ("UNRESOLVED_RENEWAL_MODE".equals(outcome)
                    || "UNRESOLVED_UPLIFT".equals(outcome)
                    || "UNRESOLVED_BASIS".equals(outcome)
                    || "MODE_OUT_OF_SLICE".equals(outcome)) {
                throw new BusinessException(
                        "Renewal price is unresolved",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        outcome);
            }
            if (!"PRICED".equals(outcome) && !"START_FROM_SCRATCH".equals(outcome)) {
                throw failed();
            }
            return data;
        } catch (BusinessException ex) {
            throw ex;
        } catch (ResourceAccessException ex) {
            throw new BusinessException("Pricing unavailable", HttpStatus.SERVICE_UNAVAILABLE, "PRICING_UNAVAILABLE");
        } catch (RestClientResponseException ex) {
            int statusValue = ex.getStatusCode().value();
            if (statusValue == HttpStatus.UNAUTHORIZED.value() || statusValue == HttpStatus.FORBIDDEN.value()) {
                throw new BusinessException("Pricing unavailable", HttpStatus.SERVICE_UNAVAILABLE, "PRICING_UNAVAILABLE");
            }
            if (statusValue == HttpStatus.UNPROCESSABLE_CONTENT.value()) {
                String code = extractText(ex, "errorCode", "UNRESOLVED_BASIS");
                String message = extractText(ex, "message", "Renewal pricing refused");
                throw new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, code);
            }
            if (ex.getStatusCode().is4xxClientError()) {
                String code = extractText(ex, "errorCode", "INVALID_RENEWAL_REQUEST");
                String message = extractText(ex, "message", "Renewal pricing rejected");
                HttpStatus status = HttpStatus.resolve(statusValue);
                if (status == null) throw failed();
                throw new BusinessException(message, status, code);
            }
            throw failed();
        } catch (IOException | RestClientException ex) {
            throw failed();
        }
    }

    private String extractText(RestClientResponseException response, String field, String fallback) {
        try {
            JsonNode body = json.readTree(response.getResponseBodyAsByteArray());
            if (body != null && body.path(field).isTextual()) {
                String text = body.path(field).asText();
                if (hasText(text)) {
                    return text;
                }
            }
        } catch (IOException ignored) {
            // Preserve upstream status even when the error payload is not a JSON ApiResponse.
        }
        return fallback;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static BusinessException failed() {
        return new BusinessException("Renewal pricing failed", HttpStatus.BAD_GATEWAY, "PRICING_RENEWAL_RESOLVE_FAILED");
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RenewalResolveRequestDto(
            String currency,
            BigDecimal exitNet,
            BigDecimal quantity,
            Integer termMonths,
            RenewalPriceAsOfPinsDto pins,
            List<RenewalResolveRungDto> rungs,
            String productExternalId,
            LocalDate effectiveOn,
            Boolean upliftAlreadyApplied,
            BigDecimal priorListUnit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RenewalPriceAsOfPinsDto(
            LocalDate actionDate,
            String actionPriceBookVersionId,
            BigDecimal actionListUnit,
            LocalDate effectiveDate,
            String effectivePriceBookVersionId,
            BigDecimal effectiveListUnit,
            LocalDate lineStart,
            String lineStartPriceBookVersionId,
            BigDecimal lineStartListUnit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RenewalResolveRungDto(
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

        public RenewalResolveRungDto(
                String kind, String sourceId, String mode, String basis,
                BigDecimal upliftPercentPoints, BigDecimal maxIncreasePct,
                Boolean notAboveList, Boolean notBelowExitNet,
                BigDecimal minIncreasePct, BigDecimal minUnitAmount,
                String priceAsOf, String retentionMarker) {
            this(kind, sourceId, mode, basis, upliftPercentPoints, maxIncreasePct,
                    notAboveList, notBelowExitNet, minIncreasePct, minUnitAmount,
                    priceAsOf, retentionMarker, null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RenewalResolveResponseDto(
            boolean preview,
            String apiVersion,
            ResolutionDto resolution) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FieldSourceDto<T>(
            T value,
            String rung,
            String sourceId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MonetaryBoundDto(
            BigDecimal exact,
            BigDecimal normalized) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResolutionDto(
            String resolution,
            BigDecimal unitPrice,
            BigDecimal extendedAmount,
            FieldSourceDto<String> mode,
            FieldSourceDto<String> basis,
            FieldSourceDto<BigDecimal> percentPoints,
            FieldSourceDto<BigDecimal> maxIncreasePct,
            FieldSourceDto<BigDecimal> minIncreasePct,
            FieldSourceDto<BigDecimal> minUnitAmount,
            FieldSourceDto<Boolean> notAboveList,
            FieldSourceDto<Boolean> notBelowExitNet,
            FieldSourceDto<String> priceAsOf,
            MonetaryBoundDto capBound,
            MonetaryBoundDto floorBound,
            MonetaryBoundDto capApplied,
            MonetaryBoundDto floorApplied,
            String appliedRuleOrPolicyId,
            String clauseId,
            Boolean rulesSuppliedPercent,
            String explanationCode,
            String retentionMarker,
            FieldSourceDto<BigDecimal> overrideUnitAmount,
            FieldSourceDto<LocalDate> priceLockUntil,
            Boolean priceLocked,
            Boolean upliftAlreadyApplied,
            Boolean startFromScratch) {
    }
}
