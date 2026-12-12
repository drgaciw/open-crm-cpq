package com.opencrm.quote.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.dto.PooledQuote;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;

@Component
public class PoolPricingClient {
    private final RestClient rest;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    public PoolPricingClient(@Qualifier("poolPricingRestClient") RestClient rest) {
        this.rest = rest;
    }

    public PricingExecuteView price(PooledQuote quote) {
        try {
            String raw = rest.post().uri("/internal/v1/pricing/pooled-quotes")
                    .contentType(MediaType.APPLICATION_JSON).body(quote).retrieve().body(String.class);
            if (raw != null) {
                ApiResponse<PricingExecuteView> response = json.readValue(raw, new TypeReference<>() {});
                if (response != null && response.isSuccess() && response.getData() != null
                        && response.getData().isSuccess()) return response.getData();
            }
        } catch (ResourceAccessException e) {
            throw new BusinessException("Pricing unavailable", HttpStatus.SERVICE_UNAVAILABLE, "PRICING_UNAVAILABLE");
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) throw PooledQuote.miss();
            if (e.getStatusCode().is4xxClientError()) {
                throw new BusinessException("Pooling refused", HttpStatus.valueOf(e.getStatusCode().value()), errorCode(e));
            }
        } catch (IOException | RestClientException e) {
            throw failed();
        }
        throw failed();
    }

    private String errorCode(RestClientResponseException response) {
        try {
            var body = json.readTree(response.getResponseBodyAsByteArray());
            if (body != null && body.path("errorCode").isTextual()) return body.path("errorCode").asText();
        } catch (IOException ignored) {
            // Preserve the upstream status even if the response isn't an ApiResponse.
        }
        return "INVALID_QUANTITY_POOL";
    }

    private static BusinessException failed() {
        return new BusinessException("Pricing failed", HttpStatus.BAD_GATEWAY, "PRICING_EXECUTE_FAILED");
    }
}
