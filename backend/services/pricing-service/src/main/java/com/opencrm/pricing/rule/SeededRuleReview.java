package com.opencrm.pricing.rule;

import java.util.List;

/**
 * Hand-reviewed summary for one exact seeded DRL body. Not inferred from custom rule text.
 */
public record SeededRuleReview(String templateId, String summary, List<String> tierEffects) {
    public String stage() {
        return switch (templateId) {
            case "rule-001", "rule-003", "rule-004" -> "LINE";
            default -> "QUOTE";
        };
    }

    /** Functional steward for the reviewed template, distinct from the row's creator. */
    public String owner() {
        return switch (templateId) {
            case "rule-006" -> "Deal Desk";
            case "rule-007", "rule-008", "rule-011" -> "Revenue Operations";
            default -> "Pricing Operations";
        };
    }

    public List<String> applicability() {
        return switch (templateId) {
            case "rule-001" -> List.of("SAAS_SEAT_NAMED");
            case "rule-002" -> List.of("Usage overage");
            case "rule-003" -> List.of("ONPREM_PERPETUAL");
            case "rule-004" -> List.of("ONPREM_CORE");
            case "rule-005" -> List.of("Perpetual entitlement", "Migration program");
            case "rule-006" -> List.of("Margin exception");
            case "rule-007" -> List.of("Amendment proration");
            case "rule-008" -> List.of("Renewal uplift", "Retention");
            case "rule-009" -> List.of("TCV");
            case "rule-010" -> List.of("ACV");
            case "rule-011" -> List.of("Churn risk");
            default -> throw new IllegalStateException("Missing reviewed scope for " + templateId);
        };
    }

    public List<String> eligibleQuoteTypes() {
        return switch (templateId) {
            case "rule-007" -> List.of("AMENDMENT");
            case "rule-008" -> List.of("RENEWAL");
            case "rule-011" -> List.of("NEW", "AMENDMENT", "EXPANSION");
            default -> List.of("NEW", "RENEWAL", "AMENDMENT", "EXPANSION");
        };
    }
}
