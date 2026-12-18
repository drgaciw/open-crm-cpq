package com.opencrm.contract.documents;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record InstallPricing(
        int version,
        UUID lifecycleChangeId,
        int lifecycleChangeRevision,
        UUID targetQuoteId,
        String inputsSnapshotRef,
        String inputDigest,
        String policyId,
        String policyVersion,
        String decisionId,
        String pricingTraceId,
        String currency,
        BigDecimal tcvDelta,
        BigDecimal arrDelta,
        BigDecimal oneTimeTotal,
        BigDecimal creditTotal,
        List<PricedLine> lines) {
}

