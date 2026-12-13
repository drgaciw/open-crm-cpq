package com.opencrm.pricing.renewal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.client.OutboundAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * DRG-539 fail-closed REST client calling {@code pricebook-service}
 * {@code POST /internal/v1/price-books/resolve-as-of}.
 *
 * <p>Attaches {@link OutboundAuth#serviceToken()} per ADR-016 Decision 5, enforces short connect/read
 * timeouts, and returns {@link Optional#empty()} on any HTTP error, timeout, or malformed payload.</p>
 */
@Component
public class RestPriceBookAsOfClient implements PriceBookAsOfClient {

    private static final Logger log = LoggerFactory.getLogger(RestPriceBookAsOfClient.class);
    static final String RESOLVE_AS_OF_PATH = "/internal/v1/price-books/resolve-as-of";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private static final ParameterizedTypeReference<ApiResponse<AsOfWireResponse>> RESPONSE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;

    @Autowired
    public RestPriceBookAsOfClient(
            @Value("${opencrm.services.pricebook.url:${opencrm.pricebook.base-url:http://localhost:8089}}") String baseUrl,
            ObjectProvider<OutboundAuth> outboundAuthProvider) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        requestFactory.setReadTimeout((int) READ_TIMEOUT.toMillis());

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory);
        OutboundAuth outboundAuth = outboundAuthProvider == null ? null : outboundAuthProvider.getIfAvailable();
        if (outboundAuth != null) {
            builder.requestInterceptor(outboundAuth.serviceToken());
        }
        this.restClient = builder.build();
    }

    private RestPriceBookAsOfClient(RestClient restClient) {
        this.restClient = restClient;
    }

    static RestPriceBookAsOfClient forRestClient(RestClient restClient) {
        return new RestPriceBookAsOfClient(restClient);
    }

    @Override
    public Optional<ResolvedAsOfPrice> resolveAsOf(PriceBookAsOfQuery query) {
        if (query == null
                || query.effectiveDate() == null
                || query.productExternalId() == null || query.productExternalId().isBlank()
                || query.currency() == null || query.currency().isBlank()) {
            return Optional.empty();
        }
        String requestedSku = query.productExternalId().trim();
        String requestedCurrency = query.currency().trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY_PATTERN.matcher(requestedCurrency).matches()) {
            return Optional.empty();
        }
        if (query.priceBookId() != null && query.priceBookId() <= 0) {
            return Optional.empty();
        }
        String requestedRegion = blankToNull(query.region());
        String requestedUom = blankToNull(query.unitOfMeasure());

        AsOfWireRequest body = new AsOfWireRequest(
                query.effectiveDate(),
                requestedSku,
                requestedCurrency,
                requestedRegion,
                requestedUom,
                query.priceBookId());
        try {
            ApiResponse<AsOfWireResponse> response = restClient.post()
                    .uri(RESOLVE_AS_OF_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(RESPONSE_TYPE);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                return Optional.empty();
            }
            AsOfWireResponse data = response.getData();
            if (data.listPrice() == null
                    || data.listPrice().signum() < 0
                    || data.priceBookVersionId() == null
                    || data.priceBookVersionId().isBlank()) {
                return Optional.empty();
            }
            if (data.currency() == null || !data.currency().trim().equalsIgnoreCase(requestedCurrency)) {
                log.warn("As-of price book currency mismatch: requested={} returned={} sku={}",
                        requestedCurrency, data.currency(), requestedSku);
                return Optional.empty();
            }
            if (data.productExternalId() == null || !data.productExternalId().trim().equals(requestedSku)) {
                log.warn("As-of price book SKU mismatch: requested={} returned={}",
                        requestedSku, data.productExternalId());
                return Optional.empty();
            }
            if (query.priceBookId() != null && !query.priceBookId().equals(data.priceBookId())) {
                log.warn("As-of price book ID mismatch: requested={} returned={}",
                        query.priceBookId(), data.priceBookId());
                return Optional.empty();
            }
            if (requestedUom != null
                    && (data.unitOfMeasure() == null || !data.unitOfMeasure().trim().equalsIgnoreCase(requestedUom))) {
                log.warn("As-of price book UOM mismatch: requested={} returned={} sku={}",
                        requestedUom, data.unitOfMeasure(), requestedSku);
                return Optional.empty();
            }
            if (requestedRegion != null && data.region() != null
                    && !data.region().trim().equalsIgnoreCase(requestedRegion)) {
                log.warn("As-of price book region mismatch: requested={} returned={} sku={}",
                        requestedRegion, data.region(), requestedSku);
                return Optional.empty();
            }
            Boolean activeFlag = null;
            if (data.status() != null && !data.status().isBlank()) {
                if (!"ACTIVE".equalsIgnoreCase(data.status().trim())) {
                    log.warn("As-of price book status is not ACTIVE: status={} sku={}",
                            data.status(), requestedSku);
                    return Optional.empty();
                }
                activeFlag = Boolean.TRUE;
            }
            if (data.effectiveDate() != null && data.effectiveDate().isAfter(query.effectiveDate())) {
                log.warn("As-of price book entry effectiveDate={} is after requested date={}",
                        data.effectiveDate(), query.effectiveDate());
                return Optional.empty();
            }
            LocalDate resolvedDate = data.effectiveDate() != null ? data.effectiveDate() : query.effectiveDate();
            return Optional.of(new ResolvedAsOfPrice(
                    data.listPrice(),
                    data.priceBookVersionId().trim(),
                    resolvedDate,
                    data.currency().trim().toUpperCase(Locale.ROOT),
                    blankToNull(data.region()),
                    data.priceBookId(),
                    activeFlag));
        } catch (Exception ex) {
            log.warn("As-of price book lookup failed closed for sku={} currency={} effectiveDate={}: {}",
                    query.productExternalId(), query.currency(), query.effectiveDate(), ex.getMessage());
            return Optional.empty();
        }
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private record AsOfWireRequest(
            LocalDate effectiveDate,
            String productExternalId,
            String currency,
            String region,
            String unitOfMeasure,
            Long priceBookId
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AsOfWireResponse(
            Long priceBookId,
            String priceBookVersionId,
            Long entryId,
            String productExternalId,
            String currency,
            String region,
            String status,
            String unitOfMeasure,
            LocalDate effectiveDate,
            BigDecimal listPrice,
            BigDecimal floorPrice
    ) {
    }
}
