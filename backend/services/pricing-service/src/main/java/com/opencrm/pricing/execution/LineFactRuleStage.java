package com.opencrm.pricing.execution;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.rules.engine.RuleDefinition;
import com.opencrm.rules.engine.RuleExecutionContext;
import com.opencrm.rules.engine.RuleExecutionResult;
import com.opencrm.rules.engine.RulesEngine;
import com.opencrm.rules.engine.RulesEngineType;
import com.opencrm.rules.model.QuoteFact;
import com.opencrm.rules.model.QuoteLineItemFact;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates configured rules written against {@link QuoteLineItemFact}, which the main pass (it inserts
 * {@link PricingLineResult}) never matches. Only runs when {@code opencrm.pricing.line-rules.enabled} is true.
 *
 * <p>A rule's {@code finalPrice} is read as the net <em>unit</em> price; the line is extended by quantity here.
 * Scheduled (ramp) lines are left alone, and a line the main pass already repriced keeps that price: neither
 * stacking nor overriding has an approved precedence. The quote fact carries only term, currency and quote ID,
 * so quote-level rules are not evaluated by this stage.
 */
@Slf4j
final class LineFactRuleStage {

    private static final String RULE_CODE_KEY = "explanationCode";

    void apply(PricingContext context, List<PricingLineResult> lines, List<Rule> activeRules, RulesEngine engine) {
        List<Rule> lineRules = activeRules.stream()
                .filter(rule -> rule.getContent() != null
                        && rule.getContent().contains(QuoteLineItemFact.class.getSimpleName()))
                .toList();
        if (lineRules.isEmpty()) return;

        QuoteFact quote = QuoteFact.builder()
                .externalId(context.getQuoteExternalId())
                .currency(context.getCurrency())
                .durationInMonths(context.getDurationInMonths() == null ? 0 : context.getDurationInMonths())
                .build();
        List<PricingLineResult> targets = lines.stream().filter(line -> line.getPricedPeriods() == null).toList();
        if (targets.isEmpty()) return;
        List<QuoteLineItemFact> facts = targets.stream().map(line -> fact(line, quote)).toList();
        List<Boolean> priceOpen = targets.stream().map(LineFactRuleStage::atListPrice).toList();

        // One session per rule, in priority order, so each change can carry that rule's explanation code.
        for (Rule rule : lineRules) {
            List<BigDecimal> prices = facts.stream().map(LineFactRuleStage::netUnitPrice).toList();
            List<Map<String, Object>> metadata = facts.stream()
                    .<Map<String, Object>>map(fact -> new HashMap<>(fact.getMetadata())).toList();
            evaluate(rule, quote, facts, engine);
            for (int i = 0; i < facts.size(); i++) {
                boolean repriced = priceOpen.get(i) && netUnitPrice(facts.get(i)).compareTo(prices.get(i)) != 0;
                if (repriced) reprice(targets.get(i), facts.get(i));
                boolean annotated = annotate(targets.get(i), metadata.get(i), facts.get(i).getMetadata());
                if (repriced || annotated) addCode(targets.get(i), rule.getExplanationCode());
            }
        }
    }

    private static QuoteLineItemFact fact(PricingLineResult line, QuoteFact quote) {
        Map<String, Object> metadata = line.getMetadata() == null
                ? new HashMap<>() : new HashMap<>(line.getMetadata());
        metadata.remove(RULE_CODE_KEY); // an output of the rules, never a caller input
        return QuoteLineItemFact.builder()
                .productExternalId(line.getProductExternalId())
                .lineItemType(line.getLineItemType())
                .quantity(line.getQuantity())
                .listPrice(line.getListPrice())
                .unitPrice(line.getListPrice())
                .discountRate(BigDecimal.ZERO)
                .quote(quote)
                .metadata(metadata)
                .build();
    }

    private static void evaluate(Rule rule, QuoteFact quote, List<QuoteLineItemFact> facts, RulesEngine engine) {
        RuleExecutionContext ruleContext = RuleExecutionContext.builder().engineType(RulesEngineType.DROOLS).build();
        ruleContext.getFacts().add(quote);
        ruleContext.getFacts().addAll(facts);
        RuleDefinition definition = RuleDefinition.builder()
                .id(String.valueOf(rule.getId()))
                .name(rule.getName())
                .content(rule.getContent())
                .priority(rule.getPriority())
                .build();
        try {
            RuleExecutionResult outcome = engine.execute(ruleContext, List.of(definition));
            if (outcome == null || !outcome.isSuccess()) {
                throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Line rule {} failed: {}", rule.getName(), ex.getMessage(), ex);
            throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
        }
    }

    private static BigDecimal netUnitPrice(QuoteLineItemFact fact) {
        return fact.getFinalPrice() == null ? fact.getListPrice() : fact.getFinalPrice();
    }

    private static boolean atListPrice(PricingLineResult line) {
        BigDecimal extended = line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity()));
        return line.getFinalPrice() != null && line.getFinalPrice().compareTo(extended) == 0
                && isZero(line.getDiscountRate()) && isZero(line.getDiscountAmount())
                && isZero(line.getSurchargeAmount());
    }

    private static boolean isZero(BigDecimal value) {
        return value == null || value.signum() == 0;
    }

    private static void reprice(PricingLineResult line, QuoteLineItemFact fact) {
        BigDecimal unit = netUnitPrice(fact);
        BigDecimal quantity = BigDecimal.valueOf(line.getQuantity());
        BigDecimal reduction = line.getListPrice().subtract(unit);
        BigDecimal rate = fact.getDiscountRate();
        if (isZero(rate) && reduction.signum() > 0) {
            rate = reduction.divide(line.getListPrice(), 4, RoundingMode.HALF_UP);
        }
        line.setUnitPrice(unit);
        line.setFinalPrice(unit.multiply(quantity));
        line.setDiscountRate(rate == null ? BigDecimal.ZERO : rate);
        line.setDiscountAmount(reduction.max(BigDecimal.ZERO).multiply(quantity));
        line.setSurchargeAmount(reduction.negate().max(BigDecimal.ZERO).multiply(quantity));
    }

    private static boolean annotate(PricingLineResult line, Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> changed = new HashMap<>();
        after.forEach((key, value) -> {
            if (!Objects.equals(before.get(key), value)) changed.put(key, value);
        });
        if (changed.isEmpty()) return false;
        Map<String, Object> metadata = line.getMetadata() == null
                ? new HashMap<>() : new HashMap<>(line.getMetadata());
        metadata.putAll(changed);
        line.setMetadata(metadata);
        Object code = changed.get(RULE_CODE_KEY);
        if (code != null) addCode(line, code.toString());
        return true;
    }

    private static void addCode(PricingLineResult line, String code) {
        if (code == null || code.isBlank()) return;
        List<String> codes = line.getExplanationCodes() == null
                ? new ArrayList<>() : new ArrayList<>(line.getExplanationCodes());
        if (!codes.contains(code)) codes.add(code);
        line.setExplanationCodes(codes);
    }
}
