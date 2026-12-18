package com.opencrm.quote.approval;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Verdict from approval-routing's EvaluateQuote. {@code configured} is false only for the test seam that
 * has no evaluator; production always calls approval-routing.
 */
public record QuotePolicyVerdict(
        boolean configured,
        String verdict,
        Long quoteVersion,
        List<Breach> breaches,
        boolean requiresSecondApprover,
        Integer policyVersion) {

    public QuotePolicyVerdict {
        breaches = breaches == null ? List.of() : List.copyOf(breaches);
    }

    public QuotePolicyVerdict(
            boolean configured,
            String verdict,
            Long quoteVersion,
            List<Breach> breaches) {
        this(configured, verdict, quoteVersion, breaches, false, null);
    }

    public QuotePolicyVerdict(
            boolean configured,
            String verdict,
            Long quoteVersion,
            List<Breach> breaches,
            boolean requiresSecondApprover) {
        this(configured, verdict, quoteVersion, breaches, requiresSecondApprover, null);
    }

    public record Breach(
            Long policyId,
            Integer policyVersion,
            String thresholdType,
            String actual,
            String limit,
            String reasonCode) {
    }

    public static QuotePolicyVerdict notConfigured() {
        return new QuotePolicyVerdict(false, "PASS", null, List.of(), false, null);
    }

    /**
     * DRG-1025: server-derived policy version for BFF forwarding to approval-routing.
     * Uses the top-level verdict policy version when present, otherwise the highest breach policy version.
     */
    public Integer resolvedPolicyVersion() {
        if (policyVersion != null) {
            return policyVersion;
        }
        return breaches.stream()
                .map(item -> item.policyVersion())
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }

    /** A blocked quote must not be written to approval-routing. */
    public boolean refusesSubmission() {
        return configured && "BLOCKED".equals(verdict);
    }

    public List<String> reasonCodes() {
        return breaches.stream()
                .map(item -> item.reasonCode())
                .filter(code -> code != null && !code.isBlank())
                .distinct()
                .toList();
    }

    public String summary() {
        if (breaches.isEmpty()) {
            return "Commercial policy blocked this quote";
        }
        return breaches.stream()
                .map(breach -> breach.thresholdType() + " actual " + breach.actual() + " against limit " + breach.limit())
                .collect(Collectors.joining("; "));
    }
}
