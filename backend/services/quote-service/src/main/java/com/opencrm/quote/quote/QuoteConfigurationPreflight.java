package com.opencrm.quote.quote;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.lineitem.QuoteLineItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Validate the persisted product selection before a new review or approval request. */
@Component
@RequiredArgsConstructor
public class QuoteConfigurationPreflight {
    private final ProductServiceClient productServiceClient;

    public void validate(Quote quote) {
        List<QuoteLineItem> lineItems = quote.getLineItems();
        if (lineItems == null || lineItems.isEmpty()) {
            throw new BusinessException("Quote must have at least one line item", "QUOTE_NO_LINE_ITEMS");
        }
        List<Long> productIds = resolveLineProductIds(lineItems);
        ConfigurationValidationResult result = productServiceClient.validateConfiguration(productIds);
        if (result.isValid()) {
            return;
        }

        List<ConfigurationViolation> violations =
                result.getViolations() == null ? List.of() : result.getViolations();
        String detail = violations.stream()
                .map(v -> {
                    String description = v.getDescription() != null ? v.getDescription() : "constraint violated";
                    String type = v.getRuleType() != null ? v.getRuleType() : "UNKNOWN";
                    return type + ": " + description;
                })
                .collect(Collectors.joining("; "));
        if (detail.isBlank()) {
            detail = "Configuration is invalid";
        }
        throw new BusinessException(
                "Quote configuration preflight failed: " + detail,
                "CONFIGURATION_PREFLIGHT_FAILED"
        );
    }

    private List<Long> resolveLineProductIds(List<QuoteLineItem> lineItems) {
        Set<Long> ids = new LinkedHashSet<>();
        for (QuoteLineItem item : lineItems) {
            String externalId = item.getProductExternalId();
            if (externalId == null || externalId.isBlank()) {
                throw new BusinessException(
                        "Line item is missing productExternalId required for configuration preflight",
                        "QUOTE_INVALID_PRODUCT_ID"
                );
            }
            try {
                ids.add(Long.parseLong(externalId.trim()));
            } catch (NumberFormatException ex) {
                throw new BusinessException(
                        "Line productExternalId must be a numeric product id for configuration preflight: "
                                + externalId,
                        "QUOTE_INVALID_PRODUCT_ID"
                );
            }
        }
        return List.copyOf(ids);
    }
}
