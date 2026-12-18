package com.opencrm.pricing.rule;

import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleLibraryEntriesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 1);

    @Test
    void activeRuleInAnEffectiveSetIsReadyWhileStoredStatusStaysVisible() {
        Rule rule = liveRule("rule \"custom\" when then end");
        RuleSet set = activeSet(TODAY.minusDays(1), null);

        RuleLibraryEntryDto entry = RuleLibraryEntries.toEntry(rule, set, 4, 2, 1, TODAY);

        assertThat(entry.getStatus()).isEqualTo(RuleStatus.ACTIVE);
        assertThat(entry.getReadiness()).isEqualTo(RuleReadiness.READY);
        assertThat(entry.getReadinessReason()).contains("Stored status is ACTIVE");
        assertThat(entry.getRulesInSet()).isEqualTo(4);
        assertThat(entry.getActiveRulesInSet()).isEqualTo(2);
        assertThat(entry.getReadyRulesInSet()).isEqualTo(1);
        assertThat(entry.isSummaryReviewed()).isFalse();
        assertThat(entry.getReviewedSummary()).isNull();
        assertThat(entry.getTierEffects()).isEmpty();
        assertThat(entry.getCustomDrlNote()).contains("Custom DRL is not interpreted");
    }

    @Test
    void activeRuleInADraftSetIsNotReady() {
        Rule rule = liveRule("rule \"custom\" when then end");
        RuleSet set = RuleSet.builder().name("Legacy").status(RuleSetStatus.DRAFT).build();

        assertThat(RuleLibraryEntries.readiness(rule, set, TODAY)).isEqualTo(RuleReadiness.NOT_READY);
        assertThat(RuleLibraryEntries.reason(rule, set, TODAY))
                .contains("Stored status is ACTIVE")
                .contains("DRAFT");
    }

    @Test
    void futureEffectiveDateAndBlankContentAreSeparateFromStoredStatus() {
        Rule rule = liveRule("rule \"custom\" when then end");
        RuleSet future = activeSet(TODAY.plusDays(3), null);
        assertThat(RuleLibraryEntries.readiness(rule, future, TODAY)).isEqualTo(RuleReadiness.NOT_READY);
        assertThat(RuleLibraryEntries.reason(rule, future, TODAY)).contains("not effective until");

        Rule blank = liveRule("  ");
        assertThat(RuleLibraryEntries.readiness(blank, future, TODAY)).isEqualTo(RuleReadiness.INERT);
        assertThat(RuleLibraryEntries.reason(blank, future, TODAY)).contains("no content");
    }

    @Test
    void draftRuleWithContentIsNotReadyAndDoesNotInventTiers() {
        Rule rule = Rule.builder()
                .name("draft")
                .status(RuleStatus.DRAFT)
                .content("if ($qty >= 1000) discount = 0.99")
                .ruleType(RuleType.PRICING)
                .priority(100)
                .conditionGroup("[\"QUANTITY\", \"NOT_A_KNOWN_CODE\"]")
                .build();
        RuleSet set = activeSet(null, null);

        RuleLibraryEntryDto entry = RuleLibraryEntries.toEntry(rule, set, 1, 0, 0, TODAY);

        assertThat(entry.getReadiness()).isEqualTo(RuleReadiness.NOT_READY);
        assertThat(entry.getReadinessReason()).contains("Stored status is DRAFT");
        assertThat(entry.getConditions()).containsExactly("Quantity", "NOT_A_KNOWN_CODE");
        assertThat(entry.getTierEffects()).isEmpty();
        assertThat(entry.isSummaryReviewed()).isFalse();
    }

    @Test
    void exactSeedShowsConditionsAndTiers() {
        String body = SeededRuleCatalog.seedBodies().stream()
                .filter(candidate -> candidate.contains("Named Seat Volume Discount"))
                .findFirst()
                .orElseThrow();
        Rule rule = liveRule(body);
        rule.setConditionGroup("[\"PRODUCT_TYPE\", \"QUANTITY\", \"TERM_LENGTH\"]");
        RuleSet set = activeSet(TODAY, null);

        RuleLibraryEntryDto entry = RuleLibraryEntries.toEntry(rule, set, 11, 11, 11, TODAY);

        assertThat(entry.isSummaryReviewed()).isTrue();
        assertThat(entry.getTemplateId()).isEqualTo("rule-001");
        assertThat(entry.getReviewedSummary()).contains("12 months");
        assertThat(entry.getTierEffects()).anyMatch(line -> line.contains("18%"));
        assertThat(entry.getCustomDrlNote()).isNull();
        assertThat(entry.getConditions()).containsExactly("Product type", "Quantity", "Term length");
    }

    @Test
    void unparsedConditionGroupIsNotRewritten() {
        Rule rule = liveRule("rule \"x\" when then end");
        rule.setConditionGroup("quantity > 10 && term");
        RuleLibraryEntryDto entry = RuleLibraryEntries.toEntry(
                rule, activeSet(null, null), 1, 1, 1, TODAY);
        assertThat(entry.getConditions()).isEmpty();
        assertThat(entry.getConditionNote()).isEqualTo(RuleLibraryEntries.UNPARSED_CONDITION_GROUP);
    }

    @Test
    void readyCountIgnoresDraftAndBlankRules() {
        Rule ready = liveRule("rule \"x\" when then end");
        Rule draft = Rule.builder().status(RuleStatus.DRAFT).content("rule \"y\" when then end").build();
        Rule blank = liveRule(" ");
        RuleSet set = activeSet(null, null);
        assertThat(RuleLibraryEntries.readyCount(List.of(ready, draft, blank), set, TODAY)).isEqualTo(1);
    }

    private static Rule liveRule(String content) {
        Rule rule = Rule.builder()
                .name("r")
                .status(RuleStatus.ACTIVE)
                .content(content)
                .ruleType(RuleType.PRICING)
                .priority(100)
                .ruleSetId(9L)
                .build();
        rule.setId(1L);
        return rule;
    }

    private static RuleSet activeSet(LocalDate effective, LocalDate expiration) {
        RuleSet set = RuleSet.builder()
                .name("Core")
                .status(RuleSetStatus.ACTIVE)
                .effectiveDate(effective)
                .expirationDate(expiration)
                .build();
        set.setId(9L);
        return set;
    }
}
