package com.opencrm.quote.client;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

/**
 * Configuration validate (S2D-3a): configuration-engine's stateless evaluate, which returns the Wave F structured
 * {@link ConfigurationValidationResult}. Call the engine directly with the identity appropriate to the
 * initiating caller (ADR-016 decision 5). Product rules are scoped to the authenticated user's tenant.
 */
@Slf4j
@Component
public class ProductServiceClient {

    private static final ParameterizedTypeReference<ApiResponse<ConfigurationValidationResult>> VALIDATE_RESPONSE =
            new ParameterizedTypeReference<>() {};

    private final RestClient configurationEngineRestClient;
    private final RestClient userEvaluationClient;

    public ProductServiceClient(
            @Qualifier("configurationEngineRestClient") RestClient configurationEngineRestClient,
            @Qualifier("configurationEvaluationUserRestClient") RestClient userEvaluationClient) {
        this.configurationEngineRestClient = configurationEngineRestClient;
        this.userEvaluationClient = userEvaluationClient;
    }

    /**
     * Never retry a refused user evaluation as the service.
     */
    public ConfigurationValidationResult validateConfiguration(List<Long> productIds) {
        log.debug("Validating product configuration with configuration-engine for {} products", productIds.size());
        ApiResponse<ConfigurationValidationResult> response;
        try {
            var evaluation = SecurityUtils.getCurrentUser().isPresent()
                    ? userEvaluationClient.post().uri("/api/v1/configurations/evaluate")
                    : configurationEngineRestClient.post().uri("/internal/v1/configurations/evaluate");
            response = evaluation
                    .body(productIds)
                    .retrieve()
                    .body(VALIDATE_RESPONSE);
        } catch (RestClientException ex) {
            // The transport detail (host, port, exception text) is for the log, not the Submit banner (H-CPQ-Q-006).
            log.warn("configuration-engine evaluate failed: {}", ex.getMessage());
            throw new BusinessException(
                    "The configuration check is unavailable right now. Try submitting again in a few minutes.",
                    HttpStatus.BAD_GATEWAY,
                    "CONFIGURATION_VALIDATE_UNAVAILABLE"
            );
        }

        if (response == null || !response.isSuccess() || response.getData() == null) {
            String message = response != null && response.getMessage() != null
                    ? response.getMessage()
                    : "Configuration validate returned an empty response";
            throw new BusinessException(message, HttpStatus.BAD_GATEWAY, "CONFIGURATION_VALIDATE_FAILED");
        }

        return response.getData();
    }
}
