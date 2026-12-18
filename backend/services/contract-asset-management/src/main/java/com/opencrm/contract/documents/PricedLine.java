package com.opencrm.contract.documents;
import java.math.BigDecimal;
import java.util.UUID;

public record PricedLine(
        UUID changeLineRef,
        String productExternalId,
        String pricebookVersion,
        String configurationHash,
        String policyId,
        String policyVersion,
        String policyDecisionId,
        String pricingTraceId,
        BigDecimal unitPrice,
        BigDecimal netAmount) {
}

