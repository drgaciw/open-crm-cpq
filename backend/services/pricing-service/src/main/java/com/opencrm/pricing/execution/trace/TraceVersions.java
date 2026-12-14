package com.opencrm.pricing.execution.trace;

import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.ruleset.RuleSet;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Version labels recorded with a trace. Neither the price book resolution nor the {@code /execute} pipeline has a
 * published version number yet (BC-18 is not landed; {@code PricingProcedure} is not called by {@code /execute}), so
 * each label is the identifier that exists plus a SHA-256 of the content that was actually used. Two calculations
 * with equal labels used equal price book entries and equal rules.
 */
public final class TraceVersions {

    private TraceVersions() {
    }

    /**
     * {@code pricebook:<priceBookId|none>:sha256:<hex>} over the resolved entries in product order, or
     * {@code pricebook:none} when no resolution was made.
     */
    public static String priceBookVersion(ResolveBatchResponse book) {
        if (book == null) {
            return "pricebook:none";
        }
        StringBuilder canonical = new StringBuilder("v1|").append(book.getPriceBookId()).append('|')
                .append(book.getPriceBookCurrency());
        Map<String, ProductEntryResolveDto> entries = book.getEntries() == null ? Map.of() : book.getEntries();
        new TreeMap<>(entries).forEach((product, entry) -> {
            canonical.append('\n').append(product);
            if (entry != null) {
                canonical.append('|').append(entry.isEntryMatched())
                        .append('|').append(plain(entry.getListPrice()))
                        .append('|').append(plain(entry.getFloorPrice()))
                        .append('|').append(entry.getCurrency());
            }
        });
        return "pricebook:" + (book.getPriceBookId() == null ? "none" : book.getPriceBookId())
                + ":sha256:" + CalculationTraceCodec.sha256(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * {@code ruleset:<id>:v<ruleSetVersion>:sha256:<hex>} over the active rules in id order, or {@code ruleset:none}
     * when no rule set was active.
     */
    public static String procedureVersion(RuleSet ruleSet, List<Rule> rules) {
        if (ruleSet == null) {
            return "ruleset:none";
        }
        StringBuilder canonical = new StringBuilder("v1|").append(ruleSet.getId()).append('|')
                .append(ruleSet.getRuleSetVersion()).append('|').append(ruleSet.getEngineType());
        (rules == null ? List.<Rule>of() : rules).stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing((Rule item) -> item.getId(), Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(rule -> canonical.append('\n')
                        .append(rule.getId()).append('\u0000')
                        .append(rule.getRuleType()).append('\u0000')
                        .append(rule.getPriority()).append('\u0000')
                        .append(rule.getContent()).append('\u0000')
                        .append(rule.getConditionGroup()).append('\u0000')
                        .append(rule.getActionSet()).append('\u0000')
                        .append(rule.getConflictPolicy()).append('\u0000')
                        .append(rule.getExplanationCode()));
        return "ruleset:" + ruleSet.getId() + ":v" + ruleSet.getRuleSetVersion()
                + ":sha256:" + CalculationTraceCodec.sha256(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "null" : value.toPlainString();
    }
}
