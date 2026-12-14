package com.opencrm.approval.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

/**
 * DRG-442..445 (A2.1 / A2.3): immutable authority comparison snapshot keeping non-binding advisory
 * output strictly separate from binding server policy requirements, actual approval route tiers,
 * parallel second-reviewer enforcement, and final human disposition.
 */
public record AuthorityComparisonSnapshot(
        String advisoryTier,
        DecisionTierVocabulary advisoryVocabulary,
        BigDecimal advisoryConfidence,
        boolean advisoryDisabledOrAbsent,
        QuoteApprovalTier minimumPolicyTier,
        List<QuoteApprovalTier> actualRouteTiers,
        boolean requiresParallelSecondReviewer,
        String humanDisposition,
        DecisionTierComparator.ComparisonResult vocabularyComparison) {

    public AuthorityComparisonSnapshot {
        actualRouteTiers = actualRouteTiers == null ? List.of() : List.copyOf(actualRouteTiers);
    }

    /** Comma-separated canonical route tiers for append-only decision-record persistence. */
    public String formattedActualRouteTiers() {
        return actualRouteTiers.stream()
                .map(item -> item.name())
                .collect(Collectors.joining(","));
    }
}
