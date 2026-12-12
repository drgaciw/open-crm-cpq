package com.opencrm.approval.domain;

import java.util.Locale;
import java.util.Set;

/**
 * DRG-443 (A2.3): strictly distinct tier vocabularies across discount-review and quote-approval workflows.
 *
 * <ul>
 *   <li>{@link #DISCOUNT_REVIEW}: {@code MANAGER}, {@code DIRECTOR}, {@code VP_SALES}</li>
 *   <li>{@link #QUOTE_APPROVAL}: {@code DEAL_DESK}, {@code SALES_VP}, {@code CFO}</li>
 * </ul>
 *
 * <p>These vocabularies belong to separate populations and MUST NEVER be conflated by string similarity
 * (e.g., {@code VP_SALES} vs {@code SALES_VP}).
 */
public enum DecisionTierVocabulary {

    DISCOUNT_REVIEW(Set.of("MANAGER", "DIRECTOR", "VP_SALES")),
    QUOTE_APPROVAL(Set.of("DEAL_DESK", "SALES_VP", "CFO"));

    private final Set<String> canonicalTiers;

    DecisionTierVocabulary(Set<String> canonicalTiers) {
        this.canonicalTiers = canonicalTiers;
    }

    public Set<String> canonicalTiers() {
        return canonicalTiers;
    }

    public boolean contains(String tier) {
        String normalized = normalize(tier);
        return normalized != null && canonicalTiers.contains(normalized);
    }

    public static String normalize(String tier) {
        if (tier == null || tier.isBlank()) {
            return null;
        }
        return tier.trim().toUpperCase(Locale.ROOT);
    }
}
