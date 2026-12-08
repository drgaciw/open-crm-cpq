package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.pricing.RampPriceBasis;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.rules.engine.RuleExecutionResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * The shipped and seeded line rules match {@code QuoteLineItemFact}, but the main execute pass inserts
 * {@code PricingLineResult}. Runs a real Drools engine through {@code execute()}; Docker-free.
 */
@Tag("unit")
@DisplayName("Line-fact DRL rules through execute()")
class LineFactRuleExecutionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    /** The header V7 prefixes onto the managed V2 bodies. */
    private static final String V7_HEADER = """
            package com.opencrm.pricing.rules;
            import com.opencrm.rules.model.QuoteFact;
            import com.opencrm.rules.model.QuoteLineItemFact;
            import com.opencrm.rules.model.CustomerFact;
            """;

    private final List<Integer> rulesFired = new ArrayList<>();
    private boolean lineRulesEnabled;

    @Test
    @DisplayName("default off: seeded volume, maintenance and core-pack rules fire nothing: prices and metadata unchanged")
    void seededLineRulesAreInert() {
        PricingResult result = service(seededLineRules()).execute(request(12,
                line("SAAS_SEAT_NAMED", 500, Map.of()),
                line("ONPREM_PERPETUAL", 2, Map.of()),
                line("ONPREM_CORE", 1, Map.of("coreCount", 20))));

        assertThat(rulesFired).containsExactly(0);
        assertUntouched(result.getLineResults().get(0), "50000.00");
        assertUntouched(result.getLineResults().get(1), "200.00");
        assertUntouched(result.getLineResults().get(2), "100.00");
        assertThat(result.getLineResults().get(1).getMetadata()).doesNotContainKey("maintenanceAmount");
        assertThat(result.getLineResults().get(2).getMetadata()).doesNotContainKey("billableCores");
    }

    @Test
    @DisplayName("default off: classpath volume-discount-named-seat.drl fires nothing at quantity 500")
    void classpathVolumeRuleIsInert() {
        PricingResult result = service(List.of(rule(1, "Named Seat Volume Discount", 620,
                "DISC_VOLUME_NAMED_SEAT", classpath("/rules/volume-discount-named-seat.drl"))))
                .execute(request(12, line("SAAS_SEAT_NAMED", 500, Map.of())));

        assertThat(rulesFired).containsExactly(0);
        assertUntouched(result.getLineResults().get(0), "50000.00");
    }

    @Test
    @DisplayName("enabled: volume rule gives net unit price and extends it by quantity, per tier")
    void enabledVolumeTiers() {
        lineRulesEnabled = true;
        PricingResult result = service(seededLineRules()).execute(request(12,
                line("SAAS_SEAT_NAMED", 99, Map.of()),
                line("SAAS_SEAT_NAMED", 100, Map.of()),
                line("SAAS_SEAT_NAMED", 500, Map.of()),
                line("SAAS_SEAT_NAMED", 1000, Map.of())));

        assertUntouched(result.getLineResults().get(0), "9900.00");
        assertThat(result.getLineResults().get(0).getExplanationCodes()).isEmpty();
        assertDiscounted(result.getLineResults().get(1), "93.00", "0.07", "700.00", "9300.00");
        assertDiscounted(result.getLineResults().get(2), "88.00", "0.12", "6000.00", "44000.00");
        assertDiscounted(result.getLineResults().get(3), "82.00", "0.18", "18000.00", "82000.00");
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("145200.00");
        assertThat(result.getExplanationCodes()).doesNotContain("RULE_EXECUTION_ERROR");
    }

    @Test
    @DisplayName("enabled: a term under 12 months gets no volume discount")
    void enabledShortTerm() {
        lineRulesEnabled = true;
        PricingResult result = service(seededLineRules()).execute(request(11, line("SAAS_SEAT_NAMED", 500, Map.of())));

        assertUntouched(result.getLineResults().get(0), "50000.00");
    }

    @Test
    @DisplayName("enabled: maintenance and core-pack rules annotate lines without changing price")
    void enabledOnPremAnnotations() {
        lineRulesEnabled = true;
        PricingResult result = service(seededLineRules()).execute(request(12,
                line("ONPREM_PERPETUAL", 2, Map.of()),
                line("ONPREM_CORE", 1, Map.of("coreCount", 20)),
                line("ONPREM_CORE", 1, Map.of("explanationCode", "CALLER"))));

        PricingLineResult perpetual = result.getLineResults().get(0);
        assertUntouched(perpetual, "200.00");
        assertThat((BigDecimal) perpetual.getMetadata().get("maintenanceAmount")).isEqualByComparingTo("22.00");
        assertThat(perpetual.getExplanationCodes()).containsExactly("MAINTENANCE_STANDARD_22PCT");
        PricingLineResult cores = result.getLineResults().get(1);
        assertUntouched(cores, "100.00");
        assertThat(cores.getMetadata()).containsEntry("billableCores", 32);
        assertThat(cores.getExplanationCodes()).containsExactly("CORE_PACK_ROUND_UP");
        // No core count: the guarded seed does not fire, and caller metadata cannot mint a code.
        assertThat(result.getLineResults().get(2).getExplanationCodes()).isEmpty();
    }

    @Test
    @DisplayName("enabled: a line the main pass already repriced keeps that price")
    void enabledDoesNotStack() {
        lineRulesEnabled = true;
        List<Rule> rules = new ArrayList<>(seededLineRules());
        rules.add(rule(9, "Existing price", 900, "EXISTING", """
                package test;
                import com.opencrm.pricing.waterfall.PricingLineResult;
                import java.math.BigDecimal;
                rule "Existing price"
                when
                    $line : PricingLineResult()
                then
                    $line.setFinalPrice(new BigDecimal("40000.00"));
                end
                """));

        PricingLineResult line = service(rules).execute(request(12, line("SAAS_SEAT_NAMED", 500, Map.of())))
                .getLineResults().get(0);

        assertThat(line.getFinalPrice()).isEqualByComparingTo("40000.00");
        assertThat(line.getExplanationCodes()).doesNotContain("DISC_VOLUME_NAMED_SEAT");
    }

    @Test
    @DisplayName("enabled: a scheduled ramp line keeps the ramp pricer's tier and is not discounted again")
    void enabledSkipsScheduledLines() {
        PricingLineRequest ramp = line("SAAS_SEAT_NAMED", 500, Map.of());
        ramp.setBillingFrequency("MONTHLY");
        ramp.setSchedule(List.of(RampStep.builder().sequence(1).startMonth(1).months(12).quantity(500)
                .priceBasis(RampPriceBasis.ABSOLUTE).unitPrice(new BigDecimal("90.00")).build()));
        lineRulesEnabled = true;
        PricingExecutionService service = service(seededLineRules());
        service.setRampEnabled(true);

        PricingResult result = service.execute(request(12, ramp, line("SAAS_SEAT_NAMED", 500, Map.of())));

        PricingLineResult scheduled = result.getLineResults().get(0);
        // RampPeriodPricer already took 12% off the 90.00 commitment; a second pass would give 69.696.
        assertThat(scheduled.getUnitPrice()).isEqualByComparingTo("79.20");
        assertThat(scheduled.getFinalPrice()).isEqualByComparingTo("39600.00");
        assertThat(scheduled.getExplanationCodes()).doesNotContain("DISC_VOLUME_NAMED_SEAT");
        assertThat(result.getLineResults().get(1).getFinalPrice()).isEqualByComparingTo("44000.00");
    }

    @Test
    @DisplayName("enabled: a failing line rule fails the execution closed")
    void enabledFailsClosed() {
        lineRulesEnabled = true;
        PricingExecutionService service = service(seededLineRules());

        assertThatThrownBy(() -> service.execute(request(12,
                line("ONPREM_CORE", 1, Map.of("coreCount", "many")))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("RULE_EXECUTION_ERROR"));
    }

    private static void assertDiscounted(PricingLineResult line, String unit, String rate, String discount,
                                         String extended) {
        assertThat(line.getUnitPrice()).isEqualByComparingTo(unit);
        assertThat(line.getDiscountRate()).isEqualByComparingTo(rate);
        assertThat(line.getDiscountAmount()).isEqualByComparingTo(discount);
        assertThat(line.getFinalPrice()).isEqualByComparingTo(extended);
        assertThat(line.getExplanationCodes()).containsExactly("DISC_VOLUME_NAMED_SEAT");
    }

    private static void assertUntouched(PricingLineResult line, String extended) {
        assertThat(line.getUnitPrice()).isEqualByComparingTo("100.00");
        assertThat(line.getDiscountRate()).isEqualByComparingTo("0");
        assertThat(line.getDiscountAmount()).isEqualByComparingTo("0");
        assertThat(line.getFinalPrice()).isEqualByComparingTo(extended);
    }

    private static List<Rule> seededLineRules() {
        // V8 null-guards the managed core-pack body.
        String corePack = seededBody("Core License Pack Floor").replace(
                "eval($qli.getInt(\"coreCount\") > 0)",
                "eval($qli.getString(\"coreCount\") != null && $qli.getInt(\"coreCount\") > 0)");
        return List.of(
                rule(1, "Named Seat Volume Discount", 620, "DISC_VOLUME_NAMED_SEAT",
                        V7_HEADER + seededBody("Named Seat Volume Discount")),
                rule(4, "Core License Pack Floor", 590, "CORE_PACK_ROUND_UP", V7_HEADER + corePack),
                rule(3, "Perpetual Maintenance Price", 580, "MAINTENANCE_STANDARD_22PCT",
                        V7_HEADER + seededBody("Perpetual Maintenance Price")));
    }

    private static String seededBody(String name) {
        Matcher matcher = Pattern.compile("'(rule \"" + Pattern.quote(name) + "\".*?\\nend)'", Pattern.DOTALL)
                .matcher(classpath("/db/migration/V2__seed_default_rules.sql").replace("\r\n", "\n"));
        assertThat(matcher.find()).as("seeded body for %s", name).isTrue();
        return matcher.group(1);
    }

    private static Rule rule(long id, String name, int priority, String explanationCode, String content) {
        return Rule.builder().id(id).name(name).priority(priority).explanationCode(explanationCode)
                .content(content).build();
    }

    private static String classpath(String path) {
        try (InputStream in = LineFactRuleExecutionTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PricingLineRequest line(String type, int quantity, Map<String, Object> metadata) {
        return PricingLineRequest.builder().productExternalId("PRODUCT-1").lineItemType(type)
                .quantity(quantity).metadata(new HashMap<>(metadata)).build();
    }

    private static PricingContext request(int months, PricingLineRequest... lines) {
        return PricingContext.builder().customerExternalId("CUSTOMER-1").quoteExternalId("QUOTE-1")
                .region("NA").currency("USD").durationInMonths(months).lineItems(List.of(lines)).build();
    }

    private PricingExecutionService service(List<Rule> activeRules) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("CUSTOMER-1")).thenReturn(Optional.of(Customer.builder()
                .externalId("CUSTOMER-1").name("Customer").churnScore(25).build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("Rules").build()));
        RuleRepository rules = mock(RuleRepository.class);
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any())).thenReturn(activeRules);
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD").entries(Map.of("PRODUCT-1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(new BigDecimal("100.00")).currency("USD").build()))
                .build());
        DroolsRulesEngine engine = spy(new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        doAnswer(invocation -> {
            RuleExecutionResult outcome = (RuleExecutionResult) invocation.callRealMethod();
            rulesFired.add(outcome.getRulesFired());
            return outcome;
        }).when(engine).execute(any(), anyList());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("PRODUCT-1").productType(ProductType.SAAS_SEAT_NAMED).build()));
        PricingExecutionService service = new PricingExecutionService(customers, products, ruleSets, rules, books,
                mock(PricingAuditLogRepository.class), new PricingContextValidator(), new MetricsCalculator(),
                MAPPER, engine);
        service.setLineRulesEnabled(lineRulesEnabled);
        return service;
    }
}
