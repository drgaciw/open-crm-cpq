package com.opencrm.pricing.rule;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Maps a stored rule into a library row: readiness is computed, and DRL is summarized only on an exact seed match.
 */
final class RuleLibraryEntries {

    static final String NO_CONDITION_GROUP = "No stored condition group.";
    static final String UNPARSED_CONDITION_GROUP =
            "Condition group is not a list of codes, so it was not rewritten.";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private static final Map<String, String> CONDITION_LABELS = Map.ofEntries(
            Map.entry("PRODUCT_TYPE", "Product type"),
            Map.entry("QUANTITY", "Quantity"),
            Map.entry("TERM_LENGTH", "Term length"),
            Map.entry("USAGE", "Usage"),
            Map.entry("INCLUDED_UNITS", "Included units"),
            Map.entry("CORE_COUNT", "Core count"),
            Map.entry("ENTITLEMENT", "Entitlement"),
            Map.entry("MIGRATION_PROGRAM", "Migration program"),
            Map.entry("MARGIN", "Margin"),
            Map.entry("DEAL_TYPE", "Deal type"),
            Map.entry("TERM", "Term"),
            Map.entry("CHURN_SCORE", "Churn score"),
            Map.entry("TCV", "Total contract value"),
            Map.entry("ACV", "Annual contract value"));

    private RuleLibraryEntries() {
    }

    static RuleLibraryEntryDto toEntry(
            Rule rule,
            RuleSet ruleSet,
            long rulesInSet,
            long activeRulesInSet,
            long readyRulesInSet,
            LocalDate today) {
        return toEntry(rule, ruleSet, rulesInSet, activeRulesInSet, readyRulesInSet, today, true, false);
    }

    static RuleLibraryEntryDto toEntry(Rule rule, RuleSet ruleSet, long rulesInSet, long activeRulesInSet,
            long readyRulesInSet, LocalDate today, boolean selected, boolean linesEnabled) {
        RuleReadiness readiness = readiness(rule, ruleSet, today, selected, linesEnabled);
        SeededRuleReview review = SeededRuleCatalog.review(rule.getContent()).orElse(null);
        ConditionReading conditions = conditions(rule.getConditionGroup());
        return RuleLibraryEntryDto.builder()
                .id(rule.getId())
                .uuid(rule.getUuid())
                .name(rule.getName())
                .description(rule.getDescription())
                .ruleType(rule.getRuleType())
                .priority(rule.getPriority())
                .status(rule.getStatus())
                .ruleSetId(rule.getRuleSetId())
                .ruleSetName(ruleSet == null ? null : ruleSet.getName())
                .ruleSetStatus(ruleSet == null ? null : ruleSet.getStatus())
                .rulesInSet(rulesInSet)
                .activeRulesInSet(activeRulesInSet)
                .readyRulesInSet(readyRulesInSet)
                .readiness(readiness)
                .readinessReason(reason(rule, ruleSet, today, selected, linesEnabled))
                .effectiveDate(ruleSet == null ? null : ruleSet.getEffectiveDate())
                .expirationDate(ruleSet == null ? null : ruleSet.getExpirationDate())
                .stage(review == null ? "UNREVIEWED" : review.stage())
                .owner(review == null ? "Unassigned" : review.owner())
                .applicability(review == null ? List.of() : review.applicability())
                .eligibleQuoteTypes(review == null ? List.of() : review.eligibleQuoteTypes())
                .conditions(conditions.labels())
                .conditionNote(conditions.note())
                .summaryReviewed(review != null)
                .templateId(review == null ? null : review.templateId())
                .reviewedSummary(review == null ? null : review.summary())
                .tierEffects(review == null ? List.of() : review.tierEffects())
                .customDrlNote(review == null ? SeededRuleCatalog.CUSTOM_DRL_NOTE : null)
                .build();
    }

    static RuleReadiness readiness(Rule rule, RuleSet ruleSet, LocalDate today) {
        return readiness(rule, ruleSet, today, true, false);
    }

    static RuleReadiness readiness(Rule rule, RuleSet ruleSet, LocalDate today, boolean selected, boolean linesEnabled) {
        if (rule.getContent() == null || rule.getContent().isBlank()) {
            return RuleReadiness.INERT;
        }
        if (rule.getStatus() == RuleStatus.ACTIVE
                && ruleSet != null
                && ruleSet.getStatus() == RuleSetStatus.ACTIVE
                && inEffect(ruleSet, today) && selected && !lineBlocked(rule, linesEnabled)) {
            return RuleReadiness.READY;
        }
        return RuleReadiness.NOT_READY;
    }

    static String reason(Rule rule, RuleSet ruleSet, LocalDate today) {
        return reason(rule, ruleSet, today, true, false);
    }

    private static boolean lineBlocked(Rule rule, boolean linesEnabled) {
        return !linesEnabled && SeededRuleCatalog.review(rule.getContent())
                .map(review -> "LINE".equals(review.stage())).orElse(false);
    }

    private static String reason(Rule rule, RuleSet ruleSet, LocalDate today, boolean selected, boolean linesEnabled) {
        RuleStatus status = rule.getStatus() == null ? RuleStatus.DRAFT : rule.getStatus();
        if (rule.getContent() == null || rule.getContent().isBlank()) {
            return "Stored status is " + status + ", but the rule has no content, so pricing cannot run it.";
        }
        if (status != RuleStatus.ACTIVE) {
            return "Stored status is " + status + ". Pricing runs only rules whose status is ACTIVE.";
        }
        if (ruleSet == null) {
            return "Stored status is ACTIVE, but the rule set was not found, so pricing cannot load this rule.";
        }
        if (ruleSet.getStatus() != RuleSetStatus.ACTIVE) {
            return "Stored status is ACTIVE, but rule set \"" + ruleSet.getName() + "\" is " + ruleSet.getStatus()
                    + ", so pricing will not load this rule.";
        }
        if (ruleSet.getEffectiveDate() != null && ruleSet.getEffectiveDate().isAfter(today)) {
            return "Stored status is ACTIVE, but rule set \"" + ruleSet.getName() + "\" is not effective until "
                    + ruleSet.getEffectiveDate() + ".";
        }
        if (ruleSet.getExpirationDate() != null && ruleSet.getExpirationDate().isBefore(today)) {
            return "Stored status is ACTIVE, but rule set \"" + ruleSet.getName() + "\" expired on "
                    + ruleSet.getExpirationDate() + ".";
        }
        if (!selected) {
            return "Pricing did not select this rule set for the pricing date.";
        }
        if (lineBlocked(rule, linesEnabled)) {
            return "Line pricing is off (opencrm.pricing.line-rules.enabled=false).";
        }
        return "Stored status is ACTIVE and the rule set is active and in effect, so pricing can load this rule.";
    }

    static long readyCount(List<Rule> rules, RuleSet ruleSet, LocalDate today) {
        return rules.stream().filter(rule -> readiness(rule, ruleSet, today) == RuleReadiness.READY).count();
    }

    private static boolean inEffect(RuleSet ruleSet, LocalDate today) {
        boolean started = ruleSet.getEffectiveDate() == null || !ruleSet.getEffectiveDate().isAfter(today);
        boolean notExpired = ruleSet.getExpirationDate() == null || !ruleSet.getExpirationDate().isBefore(today);
        return started && notExpired;
    }

    private static ConditionReading conditions(String conditionGroup) {
        if (conditionGroup == null || conditionGroup.isBlank()) {
            return new ConditionReading(List.of(), NO_CONDITION_GROUP);
        }
        String trimmed = conditionGroup.trim();
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) {
            return new ConditionReading(List.of(), UNPARSED_CONDITION_GROUP);
        }
        try {
            List<String> codes = JSON.readValue(trimmed, STRING_LIST);
            List<String> labels = new ArrayList<>();
            for (String code : codes) {
                labels.add(CONDITION_LABELS.getOrDefault(code, code));
            }
            return new ConditionReading(List.copyOf(labels), null);
        } catch (Exception ex) {
            return new ConditionReading(List.of(), UNPARSED_CONDITION_GROUP);
        }
    }

    private record ConditionReading(List<String> labels, String note) {
    }
}
