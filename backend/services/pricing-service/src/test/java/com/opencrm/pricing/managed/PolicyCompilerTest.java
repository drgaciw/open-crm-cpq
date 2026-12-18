package com.opencrm.pricing.managed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.pooling.PoolEvidence;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.rules.engine.RuleExecutionResult;
import com.opencrm.rules.engine.RulesEngine;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
@DisplayName("Managed policy compiler")
class PolicyCompilerTest {

    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 1, 1);
    private static final LocalDate EXPIRATION = LocalDate.of(2027, 1, 1);
    private static final LocalDate PRICING_DATE = LocalDate.of(2026, 6, 15);

    private final PolicyCompiler compiler = new PolicyCompiler(new CurrencyRounding(RoundingMode.HALF_UP));
    private final RulesEngine engine = new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));

    @Test
    @DisplayName("named-seat volume tiers use percentage points and the seeded explanation code")
    void namedSeatVolumeTiers() {
        List<PricingLineResult> lines = List.of(
                line("SAAS_SEAT_NAMED", "SEAT", 99, "100"),
                line("SAAS_SEAT_NAMED", "SEAT", 100, "100"),
                line("SAAS_SEAT_NAMED", "SEAT", 500, "100"),
                line("SAAS_SEAT_NAMED", "SEAT", 1000, "100"),
                line("SAAS_SEAT_CONCURRENT", "SEAT", 500, "100"));

        compiler.apply(namedSeatPolicy(), 3, context(12), null, lines, engine);

        assertSkipped(lines.get(0), "QUANTITY", "9900.00");
        assertPriced(lines.get(1), "93.00", "0.07", "700.00", "0.00", "9300.00", "VOLUME", "100", "DISC_VOLUME_NAMED_SEAT");
        assertPriced(lines.get(2), "88.00", "0.12", "6000.00", "0.00", "44000.00", "VOLUME", "500", "DISC_VOLUME_NAMED_SEAT");
        assertPriced(lines.get(3), "82.00", "0.18", "18000.00", "0.00", "82000.00", "VOLUME", "1000", "DISC_VOLUME_NAMED_SEAT");
        assertSkipped(lines.get(4), "LINE_TYPE", "50000.00");
        assertThat(lines.get(1).getMetadata()).containsEntry("policyKey", "NAMED_SEAT_VOLUME");
        assertThat(lines.get(1).getMetadata()).containsEntry("policyVersion", 3);
        assertThat(lines.get(1).getMetadata().get("policyBefore")).isEqualTo(new BigDecimal("10000.00"));
        assertThat(lines.get(1).getMetadata().get("policyAfter")).isEqualTo(new BigDecimal("9300.00"));
        assertThat(lines.get(1).getFinalPrice().scale()).isEqualTo(2);
    }

    @Test
    @DisplayName("a term under the decision minimum is not discounted")
    void shortTermSkips() {
        List<PricingLineResult> lines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 500, "100"));

        compiler.apply(namedSeatPolicy(), 1, context(11), null, lines, engine);

        assertSkipped(lines.get(0), "TERM", "50000.00");
        assertThat(lines.get(0).getExplanationCodes()).isEmpty();
    }

    @Test
    @DisplayName("currency fraction digits round unit and extended amounts")
    void currencyAwareRounding() {
        PolicyDefinition policy = policy(decision("ROUND", 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "50")), null));
        List<PricingLineResult> jpy = List.of(line("SAAS_SEAT_NAMED", "SEAT", 2, "10.5"));
        List<PricingLineResult> kwd = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "1.001"));

        compiler.apply(policy, 1, context(12, "JPY"), null, jpy, engine);
        compiler.apply(policy, 1, context(12, "KWD"), null, kwd, engine);

        assertThat(jpy.get(0).getUnitPrice()).isEqualTo(new BigDecimal("5"));
        assertThat(jpy.get(0).getUnitPrice().scale()).isZero();
        assertThat(jpy.get(0).getFinalPrice()).isEqualTo(new BigDecimal("10"));
        assertThat(kwd.get(0).getUnitPrice()).isEqualTo(new BigDecimal("0.501"));
        assertThat(kwd.get(0).getUnitPrice().scale()).isEqualTo(3);
        assertThat(kwd.get(0).getFinalPrice()).isEqualTo(new BigDecimal("0.501"));
    }

    @Test
    @DisplayName("fixed, override, and surcharge actions are per unit")
    void perUnitActions() {
        List<PricingLineResult> lines = List.of(
                line("FIXED", "P", 2, "10.00"),
                line("OVERRIDE", "P", 1, "10.00"),
                line("SURCHARGE", "P", 1, "10.00"));
        PolicyDefinition policy = policy(
                decision("FIXED_RULE", 30, "EXCLUSIVE", "FIXED", 0, List.of(tier(1, "FIXED_OFF", "0.50")), null),
                decision("OVERRIDE_RULE", 20, "EXCLUSIVE", "OVERRIDE", 0, List.of(tier(1, "OVERRIDE", "42.129")), null),
                decision("SURCHARGE_RULE", 10, "EXCLUSIVE", "SURCHARGE", 0, List.of(tier(1, "SURCHARGE", "1.25")), null));

        compiler.apply(policy, 1, context(1), null, lines, engine);

        assertPriced(lines.get(0), "9.50", "0.05", "1.00", "0.00", "19.00", "FIXED_RULE", "1", "CODE_FIXED_RULE");
        assertPriced(lines.get(1), "42.13", "0.00", "0.00", "32.13", "42.13", "OVERRIDE_RULE", "1", "CODE_OVERRIDE_RULE");
        assertPriced(lines.get(2), "11.25", "0.00", "0.00", "1.25", "11.25", "SURCHARGE_RULE", "1", "CODE_SURCHARGE_RULE");
    }

    @Test
    @DisplayName("graduated tiers price each marginal band and round the band")
    void graduatedMarginalPrices() {
        PolicyDefinition policy = policy(decision("GRAD", 5, "EXCLUSIVE", "USAGE", 0,
                List.of(tier(1, "GRADUATED", "10.00"), tier(3, "GRADUATED", "7.555")), null));
        List<PricingLineResult> lines = List.of(line("USAGE", "METER", 4, "10.00"));

        compiler.apply(policy, 1, context(1), null, lines, engine);

        assertThat(lines.get(0).getFinalPrice()).isEqualTo(new BigDecimal("35.12"));
        assertThat(lines.get(0).getUnitPrice()).isEqualTo(new BigDecimal("8.78"));
        assertThat(lines.get(0).getMetadata()).containsEntry("policyTier", "3");
        assertThat(lines.get(0).getDiscountAmount()).isEqualTo(new BigDecimal("4.88"));
    }

    @Test
    @DisplayName("floor and ceiling clamp the unit price after the action")
    void floorAndCeiling() {
        PolicyDefinition policy = policy(
                decision("FLOOR", 20, "EXCLUSIVE", "LOW", 0, List.of(tier(1, "PERCENT_OFF", "18")), "90", "100", null),
                decision("CEILING", 10, "EXCLUSIVE", "HIGH", 0, List.of(tier(1, "PERCENT_OFF", "7")), "0", "80", null));
        List<PricingLineResult> lines = List.of(line("LOW", "P", 1, "100"), line("HIGH", "P", 1, "100"));

        compiler.apply(policy, 1, context(1), null, lines, engine);

        assertThat(lines.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertThat(lines.get(1).getUnitPrice()).isEqualTo(new BigDecimal("80.00"));
    }

    @Test
    @DisplayName("exclusive keeps the highest priority match and stack compounds in that order")
    void conflictPolicy() {
        PolicyDefinition exclusive = policy(
                decision("HIGH", 20, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "10")), null),
                decision("LOW", 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "20")), null));
        PolicyDefinition stack = policy(
                decision("B_FIXED", 5, "STACK", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "FIXED_OFF", "5")), null),
                decision("A_OVERRIDE", 5, "STACK", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "OVERRIDE", "50")), null));
        PolicyDefinition stackBeatsLowerExclusive = policy(
                decision("STACKED", 20, "STACK", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "10")), null),
                decision("LATER", 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "OVERRIDE", "5")), null));
        List<PricingLineResult> exclusiveLines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));
        List<PricingLineResult> stackedLines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));
        List<PricingLineResult> mixedLines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));

        compiler.apply(exclusive, 1, context(1), null, exclusiveLines, engine);
        compiler.apply(stack, 1, context(1), null, stackedLines, engine);
        compiler.apply(stackBeatsLowerExclusive, 1, context(1), null, mixedLines, engine);

        assertThat(exclusiveLines.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertThat(exclusiveLines.get(0).getMetadata()).containsEntry("policyRule", "HIGH");
        assertThat(stackedLines.get(0).getUnitPrice()).isEqualTo(new BigDecimal("45.00"));
        assertThat(stackedLines.get(0).getMetadata()).containsEntry("policyRule", "A_OVERRIDE,B_FIXED");
        assertThat(stackedLines.get(0).getExplanationCodes()).containsExactly("CODE_A_OVERRIDE", "CODE_B_FIXED");
        assertThat(mixedLines.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertThat(mixedLines.get(0).getMetadata()).containsEntry("policyRule", "STACKED");
    }

    @Test
    @DisplayName("nested all and any groups filter product, region, segment, and deal type")
    void nestedConditions() {
        Condition condition = new Condition("ALL", null, null, List.of(
                new Condition("EQ", "PRODUCT", "SKU-1", null),
                new Condition("ANY", null, null, List.of(
                        new Condition("EQ", "REGION", "US", null),
                        new Condition("EQ", "REGION", "CA", null))),
                new Condition("EQ", "SEGMENT", "ENT", null),
                new Condition("EQ", "DEAL_TYPE", "NEW", null)));
        PolicyDefinition policy = policy(decision("NESTED", 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "10")), condition));
        List<PricingLineResult> matched = List.of(line("SAAS_SEAT_NAMED", "SKU-1", 1, "100"));
        List<PricingLineResult> rejected = List.of(line("SAAS_SEAT_NAMED", "SKU-1", 1, "100"));

        compiler.apply(policy, 1, context(1, "USD", "US", "NEW"), "ENT", matched, engine);
        compiler.apply(policy, 1, context(1, "USD", "EU", "NEW"), "ENT", rejected, engine);

        assertThat(matched.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertSkipped(rejected.get(0), "CONDITION", "100");
    }

    @Test
    @DisplayName("null scope is a wildcard and a set scope must match")
    void scopeWildcardAndMismatch() {
        PolicyDefinition scoped = new PolicyDefinition("SCOPED", "Scoped policy", EFFECTIVE, EXPIRATION,
                "US", "ENT", "NEW", List.of(percentDecision("SCOPED_RULE")));
        List<PricingLineResult> wildcard = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));
        List<PricingLineResult> mismatch = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));

        compiler.apply(openPercent(), 1, context(12, "USD", "EU", "RENEWAL"), "SMB", wildcard, engine);
        compiler.apply(scoped, 1, context(12, "USD", "EU", "NEW"), "ENT", mismatch, engine);

        assertThat(wildcard.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertSkipped(mismatch.get(0), "SCOPE", "100");
    }

    @Test
    @DisplayName("the effective window is start-inclusive and end-exclusive")
    void effectiveWindow() {
        List<PricingLineResult> onStart = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));
        List<PricingLineResult> onEnd = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));
        List<PricingLineResult> undated = List.of(line("SAAS_SEAT_NAMED", "SEAT", 1, "100"));

        compiler.apply(openPercent(), 1, context(12, EFFECTIVE), null, onStart, engine);
        compiler.apply(openPercent(), 1, context(12, EXPIRATION), null, onEnd, engine);
        compiler.apply(openPercent(), 1, context(12, (LocalDate) null), null, undated, engine);

        assertThat(onStart.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
        assertSkipped(onEnd.get(0), "OUT_OF_WINDOW", "100");
        assertThat(undated.get(0).getUnitPrice()).isEqualTo(new BigDecimal("90.00"));
    }

    @Test
    @DisplayName("schedules, contracts, pools, adjusted prices, and bad quantities are left unchanged")
    void defensiveSkips() {
        PricingLineResult scheduled = line("SAAS_SEAT_NAMED", "SEAT", 100, "100");
        scheduled.setPricedPeriods(List.of(PricedPeriod.builder().sequence(1).build()));
        PricingLineResult contracted = line("SAAS_SEAT_NAMED", "SEAT", 100, "100");
        contracted.setContractedPrice(ContractedUnitPrice.ofFinal(new BigDecimal("80"), "C1"));
        PricingLineResult pooled = line("SAAS_SEAT_NAMED", "SEAT", 100, "100");
        pooled.setPool(new PoolEvidence(null, null, null, null, 0, null, null, null, null,
                null, null, null, null, null, null, null, null, null));
        PricingLineResult adjusted = line("SAAS_SEAT_NAMED", "SEAT", 1, "100");
        adjusted.setFinalPrice(new BigDecimal("80.00"));
        PricingLineResult badQuantity = line("SAAS_SEAT_NAMED", "SEAT", 1, "100");
        badQuantity.setQuantity(-1);
        List<PricingLineResult> lines = List.of(scheduled, contracted, pooled, adjusted, badQuantity);

        compiler.apply(namedSeatPolicy(), 1, context(12), null, lines, engine);

        assertSkipped(scheduled, "SCHEDULE", "10000.00");
        assertSkipped(contracted, "CONTRACT", "10000.00");
        assertSkipped(pooled, "POOLED", "10000.00");
        assertSkipped(adjusted, "ALREADY_ADJUSTED", "80.00");
        assertSkipped(badQuantity, "INVALID_QUANTITY", "100");
        assertThat(scheduled.getExplanationCodes()).isEmpty();
    }

    @Test
    @DisplayName("validation rejects unsafe structure before any rule can be emitted")
    void validationRejectsUnsafeDefinitions() {
        assertRejected(new PolicyDefinition("NAMED_SEAT_VOLUME", "Named seat volume", EFFECTIVE, EXPIRATION,
                null, null, null, List.of(new Decision("OK\"; System.exit(1);", "Volume", 1, "DISC_OK",
                        "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "1")), null, null, "EXCLUSIVE", null))),
                "DECISION_KEY");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "1")),
                new Condition("EQ", "PRODUCT", "SKU\"); System.exit(1);", null))), "CONDITION");
        assertRejected(policy(decision("OK", 1, "stack", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "1")), null)), "CONFLICT");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "101")), null)), "VALUE");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "DROP_TABLE", "1")), null)), "ACTION");
        assertRejected(policy(
                decision("SAME", 2, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "1")), null),
                decision("SAME", 1, "STACK", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "PERCENT_OFF", "2")), null)),
                "DECISION_KEY");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(500, "PERCENT_OFF", "12"), tier(100, "PERCENT_OFF", "7")), null)), "TIERS");
        assertRejected(new PolicyDefinition("KEY", "Name", EFFECTIVE, EFFECTIVE, null, null, null,
                List.of(percentDecision("ONLY"))), "EXPIRATION");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "1")), new Condition("ALL", "PRODUCT", "X", List.of()))), "CONDITION");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "1")),
                new Condition("EQ", "ACCOUNT", "ACME", null))), "CONDITION");
        assertRejected(policy(decision("OK", 1, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "10")), "20", "10", null)), "FLOOR");
    }

    @Test
    @DisplayName("emitted Drools is deterministic, ordered by priority, and free of caller prose")
    void emittedDrlIsSafeAndDeterministic() {
        Decision later = decision("LATER", 1, "STACK", "SAAS_SEAT_NAMED", 0, List.of(tier(1, "FIXED_OFF", "1")), null);
        Decision sooner = decision("SOONER", 9, "EXCLUSIVE", "SAAS_SEAT_NAMED", 12,
                List.of(tier(100, "PERCENT_OFF", "7.00"), tier(500, "PERCENT_OFF", "12")), null);
        String forward = compiler.compile(policy(sooner, later));
        String reversed = compiler.compile(policy(later, sooner));
        String again = compiler.compile(policy(sooner, later));

        assertThat(forward).isEqualTo(reversed).isEqualTo(again);
        assertThat(forward).doesNotContain("Named seat volume");
        assertThat(forward).doesNotContain("System.");
        assertThat(forward).doesNotContain("mvel");
        assertThat(forward).contains("MATCH_SOONER");
        assertThat(forward).contains("MATCH_LATER");
        assertThat(forward.indexOf("MATCH_SOONER")).isLessThan(forward.indexOf("MATCH_LATER"));
        assertThat(forward).contains("QuoteLineItemFact");
        assertThat(forward).contains("PolicyMath.resolve");
        assertThat(forward).contains("salience 2");
        assertThat(forward).contains("salience 1");
    }

    @Test
    @DisplayName("the digest binds the compiler version and the complete definition")
    void digestIncludesVersionAndDefinition() {
        PolicyDefinition left = namedSeatPolicy();
        PolicyDefinition sameNumbers = namedSeatPolicy("7.00", "12.00", "18.00");
        Decision second = decision("OTHER", 1, "STACK", "OTHER", 0, List.of(tier(1, "FIXED_OFF", "1")), null);
        Decision first = percentDecision("VOLUME");
        String digest = compiler.digest(left);

        assertThat(digest).startsWith(PolicyCompiler.VERSION + ":");
        assertThat(digest).hasSize(PolicyCompiler.VERSION.length() + 1 + 64);
        assertThat(compiler.digest(sameNumbers)).isEqualTo(digest);
        assertThat(compiler.digest(policy(second, first))).isNotEqualTo(compiler.digest(policy(first, second)));
        assertThat(compiler.compile(policy(second, first))).isEqualTo(compiler.compile(policy(first, second)));
    }

    @Test
    @DisplayName("records read ISO dates and decimal numbers, including absent optional fields")
    void jsonContract() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        PolicyDefinition definition = namedSeatPolicy();
        JsonNode tree = mapper.valueToTree(definition);
        String absent = """
                {"key":"NAMED_SEAT_VOLUME","name":"Named seat volume","effectiveDate":"2026-01-01","rules":[]}
                """;

        assertThat(tree.get("effectiveDate").asText()).isEqualTo("2026-01-01");
        assertThat(tree.get("rules").get(0).get("tiers").get(0).get("value").isNumber()).isTrue();
        assertThat(tree.get("rules").get(0).get("tiers").get(0).get("value").decimalValue())
                .isEqualByComparingTo("7");
        PolicyDefinition parsed = mapper.readValue(absent, PolicyDefinition.class);
        assertThat(parsed.expirationDate()).isNull();
        assertThat(parsed.region()).isNull();
        assertThat(parsed.rules()).isEmpty();
    }

    @Test
    @DisplayName("a failing rules engine fails the apply closed")
    void engineFailureFailsClosed() {
        RulesEngine broken = new RulesEngine() {
            @Override
            public RuleExecutionResult execute(com.opencrm.rules.engine.RuleExecutionContext context) {
                throw new UnsupportedOperationException("predefined");
            }

            @Override
            public RuleExecutionResult execute(com.opencrm.rules.engine.RuleExecutionContext context,
                    List<com.opencrm.rules.engine.RuleDefinition> rules) {
                throw new RuntimeException("drools down");
            }

            @Override
            public void invalidateCache(String ruleSetId) {
            }

            @Override
            public boolean isHealthy() {
                return false;
            }

            @Override
            public com.opencrm.rules.engine.RulesEngineType getEngineType() {
                return com.opencrm.rules.engine.RulesEngineType.DROOLS;
            }
        };
        List<PricingLineResult> lines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 100, "100"));

        assertThatThrownBy(() -> compiler.apply(namedSeatPolicy(), 1, context(12), null, lines, broken))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "RULE_EXECUTION_ERROR");
        assertThat(lines.get(0).getFinalPrice()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("apply rejects a missing engine, a bad version, and an unknown currency")
    void applyRejectsBadInvocation() {
        List<PricingLineResult> lines = List.of(line("SAAS_SEAT_NAMED", "SEAT", 100, "100"));

        assertThatThrownBy(() -> compiler.apply(namedSeatPolicy(), 1, context(12), null, lines, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> compiler.apply(namedSeatPolicy(), 0, context(12), null, lines, engine))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> compiler.apply(namedSeatPolicy(), 1, context(12, "ZZZ"), null, lines, engine))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(compiler.compile(namedSeatPolicy())).contains("PERCENT_OFF");
    }

    private void assertRejected(PolicyDefinition definition, String code) {
        assertThatThrownBy(() -> compiler.compile(definition))
                .isInstanceOf(PolicyValidationException.class)
                .hasFieldOrPropertyWithValue("code", code);
        assertThatThrownBy(() -> compiler.digest(definition))
                .isInstanceOf(PolicyValidationException.class)
                .hasFieldOrPropertyWithValue("code", code);
    }

    private static void assertPriced(PricingLineResult line, String unit, String rate, String discount,
            String surcharge, String extended, String rule, String tier, String code) {
        assertThat(line.getUnitPrice()).isEqualTo(new BigDecimal(unit));
        assertThat(line.getDiscountRate()).isEqualByComparingTo(rate);
        assertThat(line.getDiscountAmount()).isEqualTo(new BigDecimal(discount));
        assertThat(line.getSurchargeAmount()).isEqualTo(new BigDecimal(surcharge));
        assertThat(line.getFinalPrice()).isEqualTo(new BigDecimal(extended));
        assertThat(line.getMetadata()).containsEntry("policyRule", rule);
        assertThat(line.getMetadata()).containsEntry("policyTier", tier);
        assertThat(line.getMetadata()).containsKey("policySkipReason");
        assertThat(line.getMetadata().get("policySkipReason")).isNull();
        assertThat(line.getExplanationCodes()).containsExactly(code);
    }

    private static void assertSkipped(PricingLineResult line, String reason, String extended) {
        assertThat(line.getFinalPrice()).isEqualByComparingTo(extended);
        assertThat(line.getMetadata()).containsEntry("policySkipReason", reason);
        assertThat(line.getMetadata()).containsKey("policyRule");
        assertThat(line.getMetadata()).containsKey("policyTier");
        assertThat(line.getMetadata().get("policyRule")).isNull();
        assertThat(line.getMetadata().get("policyTier")).isNull();
        assertThat(line.getMetadata().get("policyBefore")).isEqualTo(line.getMetadata().get("policyAfter"));
    }

    private static PolicyDefinition namedSeatPolicy() {
        return namedSeatPolicy("7", "12", "18");
    }

    private static PolicyDefinition namedSeatPolicy(String first, String second, String third) {
        return new PolicyDefinition("NAMED_SEAT_VOLUME", "Named seat volume", EFFECTIVE, EXPIRATION,
                null, null, null, List.of(new Decision("VOLUME", "Volume", 10, "DISC_VOLUME_NAMED_SEAT",
                        "SAAS_SEAT_NAMED", 12,
                        List.of(tier(100, "PERCENT_OFF", first), tier(500, "PERCENT_OFF", second),
                                tier(1000, "PERCENT_OFF", third)),
                        null, null, "EXCLUSIVE", null)));
    }

    private static PolicyDefinition openPercent() {
        return policy(decision("OPEN", 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 0,
                List.of(tier(1, "PERCENT_OFF", "10")), null));
    }

    private static Decision percentDecision(String key) {
        return decision(key, 10, "EXCLUSIVE", "SAAS_SEAT_NAMED", 12,
                List.of(tier(100, "PERCENT_OFF", "7"), tier(500, "PERCENT_OFF", "12"),
                        tier(1000, "PERCENT_OFF", "18")),
                null);
    }

    private static PolicyDefinition policy(Decision... rules) {
        return new PolicyDefinition("NAMED_SEAT_VOLUME", "Named seat volume", EFFECTIVE, EXPIRATION,
                null, null, null, List.of(rules));
    }

    private static Decision decision(String key, int priority, String conflict, String lineType, int months,
            List<Tier> tiers, Condition condition) {
        return decision(key, priority, conflict, lineType, months, tiers, null, null, condition);
    }

    private static Decision decision(String key, int priority, String conflict, String lineType, int months,
            List<Tier> tiers, String floor, String ceiling, Condition condition) {
        return new Decision(key, "Decision " + key, priority, "CODE_" + key, lineType, months, tiers,
                floor == null ? null : new BigDecimal(floor),
                ceiling == null ? null : new BigDecimal(ceiling),
                conflict, condition);
    }

    private static Tier tier(int minimumQuantity, String action, String value) {
        return new Tier(minimumQuantity, action, new BigDecimal(value));
    }

    private static PricingContext context(int months) {
        return context(months, "USD", "US", "NEW", PRICING_DATE);
    }

    private static PricingContext context(int months, String currency) {
        return context(months, currency, "US", "NEW", PRICING_DATE);
    }

    private static PricingContext context(int months, LocalDate pricingDate) {
        return context(months, "USD", "US", "NEW", pricingDate);
    }

    private static PricingContext context(int months, String currency, String region, String dealType) {
        return context(months, currency, region, dealType, PRICING_DATE);
    }

    private static PricingContext context(int months, String currency, String region, String dealType,
            LocalDate pricingDate) {
        return PricingContext.builder()
                .quoteExternalId("Q-1")
                .currency(currency)
                .region(region)
                .subscriptionType(dealType)
                .durationInMonths(months)
                .pricingDate(pricingDate)
                .build();
    }

    private static PricingLineResult line(String lineType, String product, int quantity, String list) {
        BigDecimal listPrice = new BigDecimal(list);
        return PricingLineResult.builder()
                .productExternalId(product)
                .lineItemType(lineType)
                .quantity(quantity)
                .listPrice(listPrice)
                .unitPrice(listPrice)
                .discountRate(BigDecimal.ZERO)
                .discountAmount(BigDecimal.ZERO)
                .surchargeAmount(BigDecimal.ZERO)
                .finalPrice(listPrice.multiply(BigDecimal.valueOf(quantity)))
                .explanationCodes(new ArrayList<>())
                .metadata(new HashMap<>())
                .build();
    }
}
