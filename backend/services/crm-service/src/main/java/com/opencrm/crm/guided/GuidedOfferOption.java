package com.opencrm.crm.guided;

import java.util.Map;

/**
 * DRG-487 (A1.1 / A1.2): one candidate guided-selling offer with its required configuration
 * constraints. Required constraints are immutable during guided selection and submission.
 */
public record GuidedOfferOption(
        String productId,
        String displayName,
        Map<String, String> requiredConstraints,
        String rationale) {

    public GuidedOfferOption {
        if (productId == null || productId.isBlank()) {
            throw new IllegalArgumentException("productId is required");
        }
        requiredConstraints = requiredConstraints == null ? Map.of() : Map.copyOf(requiredConstraints);
    }
}
