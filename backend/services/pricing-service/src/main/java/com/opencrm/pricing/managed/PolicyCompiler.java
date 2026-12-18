package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.engine.RuleDefinition;
import com.opencrm.rules.engine.RuleExecutionContext;
import com.opencrm.rules.engine.RuleExecutionResult;
import com.opencrm.rules.engine.RulesEngine;
import com.opencrm.rules.engine.RulesEngineType;
import com.opencrm.rules.model.QuoteFact;
import com.opencrm.rules.model.QuoteLineItemFact;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Compiles a managed line policy into deterministic Drools and applies it through the existing rules engine.
 * Generated rules only match facts and record hits. Currency rounding and conflict handling stay in Java.
 */
@Component
public class PolicyCompiler {

    public static final String VERSION = "managed-policy-compiler/1";

    private final CurrencyRounding rounding;

    public PolicyCompiler(CurrencyRounding rounding) {
        if (rounding == null) {
            throw new IllegalArgumentException("Currency rounding is required");
        }
        this.rounding = rounding;
    }

    public String compile(PolicyDefinition definition) {
        PolicySchemas.validate(definition);
        String drl = generate(definition);
        safetyCheck(drl);
        try {
            new DroolsRuleCompiler().compileFromDrlString(drl);
        } catch (RuntimeException ex) {
            throw new PolicyValidationException("DRL", "Generated rules did not compile", ex);
        }
        return drl;
    }

    public String digest(PolicyDefinition definition) {
        PolicySchemas.validate(definition);
        byte[] hash = sha256(PolicySchemas.canonical(definition));
        return VERSION + ":" + HexFormat.of().formatHex(hash);
    }

    public void apply(PolicyDefinition definition, int version, PricingContext context, String segment,
            List<PricingLineResult> eligibleLines, RulesEngine engine) {
        if (definition == null || context == null || eligibleLines == null || engine == null) {
            throw new IllegalArgumentException("Policy apply requires a definition, context, lines, and rules engine");
        }
        if (version < 1) {
            throw new IllegalArgumentException("Policy version must be positive");
        }
        PolicySchemas.validate(definition);
        if (eligibleLines.isEmpty()) {
            return;
        }
        rounding.round(BigDecimal.ZERO, context.getCurrency());
        if (outOfWindow(definition, context)) {
            stampAll(definition, version, context, eligibleLines, "OUT_OF_WINDOW");
            return;
        }
        if (outOfScope(definition, context, segment)) {
            stampAll(definition, version, context, eligibleLines, "SCOPE");
            return;
        }
        List<PricingLineResult> executable = new ArrayList<>();
        for (PricingLineResult line : eligibleLines) {
            String skip = skipReason(line);
            if (skip == null) {
                executable.add(line);
            } else {
                BigDecimal before = money(line, context.getCurrency());
                stamp(line, definition, version, before, before, null, null, skip, List.of());
            }
        }
        if (executable.isEmpty()) {
            return;
        }
        execute(definition, version, context, segment, executable, engine);
    }

    private void execute(PolicyDefinition definition, int version, PricingContext context, String segment,
            List<PricingLineResult> lines, RulesEngine engine) {
        String drl = compile(definition);
        QuoteFact quote = quote(context, segment);
        Map<QuoteLineItemFact, PricingLineResult> owners = new IdentityHashMap<>();
        List<QuoteLineItemFact> facts = new ArrayList<>();
        for (PricingLineResult line : lines) {
            QuoteLineItemFact fact = fact(line, quote);
            facts.add(fact);
            owners.put(fact, line);
        }
        List<Object> hits = new ArrayList<>();
        List<Object> outcomes = new ArrayList<>();
        RuleExecutionContext execution = RuleExecutionContext.builder()
                .ruleSetId(definition.key())
                .ruleSetVersion(Integer.toString(version))
                .engineType(RulesEngineType.DROOLS)
                .build();
        if (execution.getFacts() == null) {
            execution.setFacts(new ArrayList<>());
        }
        if (execution.getGlobals() == null) {
            execution.setGlobals(new HashMap<>());
        }
        execution.getFacts().add(quote);
        execution.getFacts().addAll(facts);
        execution.getGlobals().put("policyHits", hits);
        execution.getGlobals().put("policyOutcomes", outcomes);
        execution.getGlobals().put("currencyRounding", rounding);
        execution.getGlobals().put("policyDefinition", definition);
        RuleDefinition rule = RuleDefinition.builder()
                .id(definition.key())
                .name(definition.key())
                .content(drl)
                .build();
        RuleExecutionResult result = fire(engine, execution, rule);
        if (result == null || !result.isSuccess()) {
            throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
        }
        if (outcomes.size() != lines.size()) {
            throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
        }
        for (Object item : outcomes) {
            if (!(item instanceof PolicyOutcome outcome) || !owners.containsKey(outcome.line())) {
                throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
            }
            PricingLineResult line = owners.get(outcome.line());
            if (outcome.skipReason() == null) {
                line.setUnitPrice(outcome.unitPrice());
                line.setFinalPrice(outcome.finalPrice());
                line.setDiscountRate(outcome.discountRate());
                line.setDiscountAmount(outcome.discountAmount());
                line.setSurchargeAmount(outcome.surchargeAmount());
            }
            stamp(line, definition, version, outcome.before(), outcome.after(), outcome.policyRule(),
                    outcome.policyTier(), outcome.skipReason(), outcome.explanationCodes());
        }
    }

    private static RuleExecutionResult fire(RulesEngine engine, RuleExecutionContext execution, RuleDefinition rule) {
        try {
            return engine.execute(execution, List.of(rule));
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
        }
    }

    private String generate(PolicyDefinition definition) {
        List<Decision> ordered = PolicySchemas.byPriority(definition);
        StringBuilder drl = new StringBuilder(1024);
        drl.append("package com.opencrm.pricing.managed.drl;\n\n");
        drl.append("dialect \"java\"\n\n");
        drl.append("import com.opencrm.rules.model.QuoteFact;\n");
        drl.append("import com.opencrm.rules.model.QuoteLineItemFact;\n");
        drl.append("import com.opencrm.pricing.managed.PolicyMath;\n\n");
        drl.append("global java.util.List policyHits;\n");
        drl.append("global java.util.List policyOutcomes;\n");
        drl.append("global com.opencrm.pricing.currency.CurrencyRounding currencyRounding;\n");
        drl.append("global com.opencrm.pricing.managed.PolicyDefinition policyDefinition;\n\n");
        for (int i = 0; i < ordered.size(); i++) {
            appendMatch(drl, ordered.get(i), ordered.size() - i);
        }
        drl.append("rule \"RESOLVE_managed_policy\"\n");
        drl.append("salience 0\n");
        drl.append("no-loop true\n");
        drl.append("when\n");
        drl.append("    $line: QuoteLineItemFact()\n");
        drl.append("    $quote: QuoteFact(this == $line.quote)\n");
        drl.append("then\n");
        drl.append("    PolicyMath.resolve($line, $quote, policyHits, policyOutcomes, currencyRounding, policyDefinition);\n");
        drl.append("end\n");
        return drl.toString();
    }

    private static void appendMatch(StringBuilder drl, Decision decision, int salience) {
        String encoded = "";
        if (decision.condition() != null) {
            encoded = PolicyExpressions.encode(decision.condition());
            if (!PolicyExpressions.same(decision.condition(), PolicyExpressions.parse(encoded))) {
                throw new PolicyValidationException("CONDITION", "Condition did not round-trip");
            }
        }
        int minimumQuantity = decision.tiers().get(0).minimumQuantity();
        drl.append("rule \"MATCH_").append(decision.key()).append("\"\n");
        drl.append("salience ").append(salience).append('\n');
        drl.append("no-loop true\n");
        drl.append("when\n");
        drl.append("    $line: QuoteLineItemFact(lineItemType == \"").append(decision.lineItemType())
                .append("\", quantity >= ").append(minimumQuantity).append(")\n");
        drl.append("    $quote: QuoteFact(this == $line.quote, durationInMonths >= ")
                .append(decision.minimumMonths()).append(")\n");
        if (!encoded.isEmpty()) {
            drl.append("    eval(PolicyMath.matches($line, $quote, \"").append(encoded).append("\"))\n");
        }
        drl.append("then\n");
        drl.append("    policyHits.add(PolicyMath.hit($line, \"").append(decision.key()).append("\", ")
                .append(decision.priority()).append(", \"").append(decision.conflictPolicy()).append("\", \"")
                .append(decision.explanationCode()).append("\", \"").append(literal(decision.floor()))
                .append("\", \"").append(literal(decision.ceiling())).append("\", \"")
                .append(PolicyExpressions.tierSpec(decision.tiers())).append("\"));\n");
        drl.append("end\n\n");
    }

    private static String literal(BigDecimal value) {
        return value == null ? "" : PolicySchemas.plain(value);
    }

    private static void safetyCheck(String drl) {
        if (drl.contains("System.") || drl.contains("Runtime.") || drl.contains("ProcessBuilder")
                || drl.contains("mvel") || drl.indexOf('\r') >= 0) {
            throw new PolicyValidationException("DRL", "Generated rules failed the safety check");
        }
    }

    private void stampAll(PolicyDefinition definition, int version, PricingContext context,
            List<PricingLineResult> lines, String reason) {
        for (PricingLineResult line : lines) {
            BigDecimal before = money(line, context.getCurrency());
            stamp(line, definition, version, before, before, null, null, reason, List.of());
        }
    }

    private static void stamp(PricingLineResult line, PolicyDefinition definition, int version, BigDecimal before,
            BigDecimal after, String rule, String tier, String skipReason, List<String> codes) {
        Map<String, Object> metadata = line.getMetadata() == null
                ? new HashMap<>() : new HashMap<>(line.getMetadata());
        metadata.put("policyKey", definition.key());
        metadata.put("policyVersion", version);
        metadata.put("policyRule", rule);
        metadata.put("policyTier", tier);
        metadata.put("policyBefore", before);
        metadata.put("policyAfter", after);
        metadata.put("policySkipReason", skipReason);
        line.setMetadata(metadata);
        if (codes.isEmpty()) {
            return;
        }
        List<String> explanations = line.getExplanationCodes() == null
                ? new ArrayList<>() : new ArrayList<>(line.getExplanationCodes());
        for (String code : codes) {
            if (code != null && !code.isBlank() && !explanations.contains(code)) {
                explanations.add(code);
            }
        }
        line.setExplanationCodes(explanations);
    }

    private BigDecimal money(PricingLineResult line, String currency) {
        if (line.getFinalPrice() != null) {
            return rounding.round(line.getFinalPrice(), currency);
        }
        if (line.getListPrice() == null || line.getQuantity() == null || line.getQuantity() < 0) {
            return null;
        }
        return rounding.round(line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity())), currency);
    }

    private static QuoteFact quote(PricingContext context, String segment) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("region", context.getRegion());
        metadata.put("segment", segment);
        metadata.put("dealType", context.getSubscriptionType());
        return QuoteFact.builder()
                .externalId(context.getQuoteExternalId())
                .subscriptionType(context.getSubscriptionType())
                .durationInMonths(context.getDurationInMonths() == null ? 0 : context.getDurationInMonths())
                .currency(context.getCurrency())
                .metadata(metadata)
                .build();
    }

    private static QuoteLineItemFact fact(PricingLineResult line, QuoteFact quote) {
        return QuoteLineItemFact.builder()
                .productExternalId(line.getProductExternalId())
                .lineItemType(line.getLineItemType())
                .quantity(line.getQuantity())
                .listPrice(line.getListPrice())
                .unitPrice(line.getListPrice())
                .finalPrice(line.getFinalPrice())
                .quote(quote)
                .metadata(new HashMap<>())
                .build();
    }

    private static String skipReason(PricingLineResult line) {
        if (line.getPricedPeriods() != null) {
            return "SCHEDULE";
        }
        if (line.getContractedPrice() != null) {
            return "CONTRACT";
        }
        if (line.getPool() != null) {
            return "POOLED";
        }
        if (line.getQuantity() == null || line.getQuantity() < 1) {
            return "INVALID_QUANTITY";
        }
        if (line.getListPrice() == null || line.getListPrice().signum() < 0) {
            return "INVALID_PRICE";
        }
        if (alreadyAdjusted(line)) {
            return "ALREADY_ADJUSTED";
        }
        return null;
    }

    private static boolean alreadyAdjusted(PricingLineResult line) {
        BigDecimal expected = line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity()));
        if (line.getFinalPrice() != null && line.getFinalPrice().compareTo(expected) != 0) {
            return true;
        }
        if (line.getUnitPrice() != null && line.getUnitPrice().compareTo(line.getListPrice()) != 0) {
            return true;
        }
        return nonzero(line.getDiscountRate()) || nonzero(line.getDiscountAmount()) || nonzero(line.getSurchargeAmount());
    }

    private static boolean nonzero(BigDecimal value) {
        return value != null && value.signum() != 0;
    }

    private static boolean outOfWindow(PolicyDefinition definition, PricingContext context) {
        LocalDate date = context.getPricingDate();
        if (date == null) {
            return false;
        }
        if (date.isBefore(definition.effectiveDate())) {
            return true;
        }
        return definition.expirationDate() != null && !date.isBefore(definition.expirationDate());
    }

    private static boolean outOfScope(PolicyDefinition definition, PricingContext context, String segment) {
        if (definition.region() != null && !definition.region().equals(context.getRegion())) {
            return true;
        }
        if (definition.segment() != null && !definition.segment().equals(segment)) {
            return true;
        }
        return definition.dealType() != null && !definition.dealType().equals(context.getSubscriptionType());
    }

    private static byte[] sha256(String canonical) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
