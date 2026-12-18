package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.CostBasisStaleness;
import com.opencrm.pricing.cost.CostComponent;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.execution.margin.LineMargin;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.execution.margin.MarginStage;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-438 margin slice, end to end through {@link PricingExecutionService}: placeholder parity, cost-basis
 * margin per line and per period, fail closed, the audit and waterfall trace, and replay.
 */
@Tag("unit")
class PricingMarginExecutionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Clock CLOCK = Clock.fixed(
            LocalDate.of(2026, 10, 15).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private CustomerRepository customerRepository;
    private PricingProductRepository productRepository;
    private PriceBookResolutionClient priceBookResolutionClient;
    private PricingAuditLogRepository auditLogRepository;
    private final List<PricingAuditLog> audits = new ArrayList<>();
    private final AtomicInteger lookups = new AtomicInteger();
    private final AtomicReference<String> seatCost = new AtomicReference<>("10.48");
    private final AtomicReference<Long> seatVersion = new AtomicReference<>(1L);
    private final AtomicReference<ProductType> seatType = new AtomicReference<>(ProductType.SAAS_SEAT_NAMED);

    private final CostBasisLookup fakeLookup = (product, _, _) -> {
        lookups.incrementAndGet();
        if (!"PROD-SEAT".equals(product)) {
            return Optional.empty();
        }
        return Optional.of(new UnitCost(product, "seat", new BigDecimal(seatCost.get()), "USD",
                LocalDate.of(2026, 10, 1), seatVersion.get(),
                Map.of(CostComponent.DIRECT, new BigDecimal(seatCost.get()))));
    };

    @BeforeEach
    void setUp() {
        customerRepository = mock(CustomerRepository.class);
        productRepository = mock(PricingProductRepository.class);
        priceBookResolutionClient = mock(PriceBookResolutionClient.class);
        auditLogRepository = mock(PricingAuditLogRepository.class);
        when(auditLogRepository.save(any(PricingAuditLog.class))).thenAnswer(invocation -> {
            PricingAuditLog log = invocation.getArgument(0);
            log.setUuid("audit-" + (audits.size() + 1));
            audits.addFirst(log);
            return log;
        });
        // The bounded replay query (m2): newest first, cost-basis rows only, at most 20.
        when(auditLogRepository.findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc(
                anyString(), anyString())).thenAnswer(invocation -> audits.stream()
                .filter(a -> invocation.getArgument(0).equals(a.getQuoteExternalId()) && a.getWaterfallTrace() != null
                        && a.getWaterfallTrace().startsWith(invocation.getArgument(1)))
                .limit(20).toList());
    }

    private PricingExecutionService service(MarginSource source, CostBasisLookup lookup, Clock clock) {
        RuleSetRepository ruleSetRepository = mock(RuleSetRepository.class);
        when(ruleSetRepository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(new ArrayList<>());
        PricingExecutionService service = new PricingExecutionService(customerRepository, productRepository,
                ruleSetRepository, mock(RuleRepository.class), priceBookResolutionClient, auditLogRepository,
                new PricingContextValidator(), new MetricsCalculator(AcvVersion.TERM_YEARS), MAPPER,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        service.setRampEnabled(true);
        if (source != null) {
            service.setMarginConfiguration(source, new CostBasisMarginEvaluator(lookup, clock));
        }
        return service;
    }

    // ---- placeholder: nothing changes ----

    /**
     * m7: placeholder mode is compared with the execute golden outputs recorded before this wave
     * ({@code fixtures/pricing/execute/*.json}, {@code expected}), through the same harness and normalisation as
     * {@link PricingExecuteGoldenFixtureTest}, not with another code path of this wave.
     */
    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource({
            "01-list-price-baseline.json, default", "01-list-price-baseline.json, placeholder",
            "02-multi-line-override.json, default", "02-multi-line-override.json, placeholder",
            "03-override-only.json, default", "03-override-only.json, placeholder",
            "04-evaluate-mapped-happy-path.json, default", "04-evaluate-mapped-happy-path.json, placeholder"})
    @DisplayName("placeholder: execute matches the pre-wave golden output, with no margin evidence or trace")
    void placeholderMatchesExecuteGolden(String fixture, String mode) throws Exception {
        JsonNode root = fixture("execute/" + fixture);
        PricingContext request = MAPPER.treeToValue(root.get("request"), PricingContext.class);
        stubGolden(root.get("stubs"));
        // The golden harness: a mocked rules engine and no rule sets.
        PricingExecutionService service = new PricingExecutionService(customerRepository, productRepository,
                goldenRuleSets(), mock(RuleRepository.class), priceBookResolutionClient, auditLogRepository,
                new PricingContextValidator(), new MetricsCalculator(), MAPPER, mock(DroolsRulesEngine.class));
        if ("placeholder".equals(mode)) {
            service.setMarginConfiguration(MarginSource.PLACEHOLDER, new CostBasisMarginEvaluator(fakeLookup, CLOCK));
        }

        PricingResult result = service.execute(request);

        // Margin evidence would live in line metadata, which the golden harness strips: check it is absent first.
        assertThat(result.getLineResults()).allSatisfy(line -> assertThat(line.getMetadata() == null
                ? Map.<String, Object>of() : line.getMetadata()).doesNotContainKeys("margin", "marginGovernance"));
        JsonNode expected = root.get("expected").deepCopy();
        ObjectNode actual = MAPPER.valueToTree(result);
        stripGoldenNoise(actual);
        normalizeNumbers(expected);
        normalizeNumbers(actual);
        assertThat(actual.get("success")).isEqualTo(expected.get("success"));
        assertThat(actual.get("approvalState")).isEqualTo(expected.get("approvalState"));
        assertThat(actual.get("lineResults")).isEqualTo(expected.get("lineResults"));
        assertThat(actual.get("waterfall")).isEqualTo(expected.get("waterfall"));
        // Byte-for-byte financial metrics: estimatedMarginPct 40.0, and no marginFraction or marginSource key.
        assertThat(actual.get("financialMetrics")).isEqualTo(expected.get("financialMetrics"));
        // The base audit trace is unchanged in placeholder mode: the plain waterfall, never the margin wrapper.
        assertThat(audits.getFirst().getWaterfallTrace())
                .isEqualTo(MAPPER.writeValueAsString(result.getWaterfall()))
                .doesNotStartWith("{\"margin\":");
        assertThat(lookups).hasValue(0);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ramp/ac-01-absolute-three-year.json", "ramp/ac-02-quantity-named-seat.json"})
    @DisplayName("placeholder: ramp figures match the pre-wave ramp goldens and margin stays the 40.0 placeholder")
    void placeholderMatchesRampGolden(String fixture) throws Exception {
        PricingResult result = execute(service(MarginSource.PLACEHOLDER, fakeLookup, CLOCK), fixture);
        JsonNode expected = fixture(fixture).get("expected");

        assertThat(result.getFinancialMetrics().getTcv()).isEqualByComparingTo(expected.get("tcv").decimalValue());
        assertThat(result.getFinancialMetrics().getAcv()).isEqualByComparingTo(expected.get("acv").decimalValue());
        assertThat(result.getFinancialMetrics().getArr()).isEqualByComparingTo(expected.get("arr").decimalValue());
        assertThat(result.getFinancialMetrics().getExitArr())
                .isEqualByComparingTo(expected.get("exitArr").decimalValue());
        List<PricedPeriod> periods = result.getLineResults().getFirst().getPricedPeriods();
        assertThat(periods).hasSize(expected.get("periodAmounts").size());
        for (int i = 0; i < expected.get("periodAmounts").size(); i++) {
            assertThat(periods.get(i).getPeriodAmount())
                    .isEqualByComparingTo(expected.get("periodAmounts").get(i).decimalValue());
        }
        assertThat(result.getFinancialMetrics().getEstimatedMarginPct()).isEqualByComparingTo("40.0");
        JsonNode metrics = tree(result).get("financialMetrics");
        assertThat(metrics.has("marginFraction")).isFalse();
        assertThat(metrics.has("marginSource")).isFalse();
        assertThat(result.getLineResults()).allSatisfy(line -> assertThat(line.getMetadata())
                .doesNotContainKeys("margin", "marginGovernance"));
        // The base audit trace is unchanged in placeholder mode: the plain waterfall, never the margin wrapper.
        assertThat(audits.getFirst().getWaterfallTrace())
                .isEqualTo(MAPPER.writeValueAsString(result.getWaterfall()))
                .doesNotStartWith("{\"margin\":");
        assertThat(lookups).hasValue(0);
    }

    // ---- cost basis ----

    @Test
    @DisplayName("cost-basis on AC-02: margin per period and line, quote margin, and no margin routing")
    void costBasisAc02() throws Exception {
        PricingResult result = execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK),
                "ramp/ac-02-quantity-named-seat.json");

        assertThat(result.getFinancialMetrics().getMarginFraction()).isEqualByComparingTo("0.7217");
        assertThat(result.getFinancialMetrics().getEstimatedMarginPct()).isEqualByComparingTo("72.17");
        assertThat(result.getFinancialMetrics().getMarginSource()).isEqualTo("cost-basis");
        LineMargin line = (LineMargin) result.getLineResults().getFirst().getMetadata().get("margin");
        assertThat(line.getPeriods()).extracting(p -> p.getMarginFraction().toPlainString())
                .containsExactly("0.7380", "0.7182", "0.7182");
        // AC-02's 7% tier lowers the unit price, which ramp governance routes as a step-down; margin adds nothing.
        assertThat(result.getExplanationCodes()).noneMatch(code -> code.startsWith("MARGIN_"));
        assertThat(result.getLineResults().getFirst().getMetadata()).doesNotContainKey("marginGovernance");
        // The ramp golden figures are untouched by the margin mode.
        assertThat(result.getFinancialMetrics().getTcv()).isEqualByComparingTo("135600.00");
    }

    @Test
    @DisplayName("audit and waterfall trace record margin, source, unit cost with effectiveFrom and version")
    void auditTrace() throws Exception {
        execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-02-quantity-named-seat.json");

        JsonNode trace = MAPPER.readTree(audits.getFirst().getWaterfallTrace());
        assertThat(trace.has("waterfall")).isTrue();
        JsonNode margin = trace.get("margin");
        assertThat(margin.get("source").asText()).isEqualTo("cost-basis");
        JsonNode period = margin.get("lines").get(0).get("periods").get(1);
        assertThat(period.get("sequence").asInt()).isEqualTo(2);
        assertThat(period.get("marginFraction").decimalValue()).isEqualByComparingTo("0.7182");
        assertThat(period.get("unitCost").get("unitCost").decimalValue()).isEqualByComparingTo("10.48");
        assertThat(period.get("unitCost").get("effectiveFrom").asText()).isEqualTo("2026-10-01");
        assertThat(period.get("unitCost").get("version").asLong()).isEqualTo(1L);
        // The waterfall trace pins the whole cost row: product, component amounts, version and effective date.
        assertThat(period.get("unitCost").get("productExternalId").asText()).isEqualTo("PROD-SEAT");
        assertThat(period.get("unitCost").get("components").get("DIRECT").decimalValue()).isEqualByComparingTo("10.48");
        assertThat(period.get("costAsOf").asText()).isEqualTo("2027-10-15");
        // The output snapshot carries the same evidence on the line.
        JsonNode output = MAPPER.readTree(audits.getFirst().getOutputSnapshot());
        assertThat(output.at("/lineResults/0/metadata/margin/periods/0/unitCost/version").asLong()).isEqualTo(1L);
        assertThat(output.at("/financialMetrics/marginSource").asText()).isEqualTo("cost-basis");
    }

    @Test
    @DisplayName("missing cost: no margin anywhere (never 40.0), DEAL_DESK, reason names the product, trace records why")
    void missingCostFailsClosed() throws Exception {
        PricingResult result = execute(service(MarginSource.COST_BASIS, (_, _, _) -> Optional.empty(), CLOCK),
                "ramp/ac-02-quantity-named-seat.json");

        assertThat(result.getFinancialMetrics().getEstimatedMarginPct()).isNull();
        assertThat(result.getFinancialMetrics().getMarginFraction()).isNull();
        assertThat(result.getApprovalState()).isEqualTo("PENDING");
        assertThat(result.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(result.getExplanationCodes()).contains("MARGIN_COST_MISSING: PROD-SEAT");
        assertThat(result.getWaterfall().getApprovalState()).isEqualTo("PENDING");
        JsonNode metrics = tree(result).get("financialMetrics");
        assertThat(metrics.get("estimatedMarginPct").isNull()).isTrue();
        assertThat(metrics.has("marginFraction")).isFalse();
        assertThat(metrics.get("marginSource").asText()).isEqualTo("cost-basis");
        JsonNode period = MAPPER.readTree(audits.getFirst().getWaterfallTrace()).at("/margin/lines/0/periods/0");
        assertThat(period.get("missingCostReason").asText()).isEqualTo("MARGIN_COST_MISSING");
        assertThat(period.has("marginFraction")).isFalse();
    }

    @Test
    @DisplayName("AC-16 end to end: one period under the floor routes, and the governing period is named")
    void ac16EndToEnd() throws Exception {
        seatCost.set("26.00"); // p1 net 40.00 → 0.3500 (at floor); p2/p3 net 37.20 → 0.3010 (under)
        PricingResult result = execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK),
                "ramp/ac-02-quantity-named-seat.json");
        assertThat(result.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(result.getExplanationCodes()).contains("MARGIN_BELOW_FLOOR");
        Map<?, ?> governing = (Map<?, ?>) result.getLineResults().getFirst().getMetadata().get("marginGovernance");
        assertThat(governing.get("governingPeriod")).isEqualTo(2);
        assertThat((BigDecimal) governing.get("marginFraction")).isEqualByComparingTo("0.3010");
    }

    // ---- owner decision 2: the floor governs recurring SaaS and support only ----

    @Test
    @DisplayName("an out-of-scope type under the floor gets a margin but no routing; the same line as SaaS routes")
    void outOfScopeTypeIsNotRouted() throws Exception {
        seatCost.set("39.00"); // net 40.00 -> margin 0.0250, far under the floor
        seatType.set(ProductType.ONPREM_PERPETUAL);
        PricingResult outOfScope = executeFlat(service(MarginSource.COST_BASIS, fakeLookup, CLOCK));
        assertThat(outOfScope.getApprovalTier()).isNull();
        assertThat(outOfScope.getExplanationCodes()).noneMatch(code -> code.startsWith("MARGIN_"));
        LineMargin margin = (LineMargin) outOfScope.getLineResults().getFirst().getMetadata().get("margin");
        assertThat(margin.getMarginFraction()).isEqualByComparingTo("0.0250");
        assertThat(outOfScope.getFinancialMetrics().getMarginFraction()).isEqualByComparingTo("0.0250");
        assertThat(outOfScope.getLineResults().getFirst().getMetadata().get("marginFloor")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("productType", "ONPREM_PERPETUAL").containsEntry("floorApplies", false);

        audits.clear();
        seatType.set(ProductType.SAAS_SEAT_NAMED);
        PricingResult inScope = executeFlat(service(MarginSource.COST_BASIS, fakeLookup, CLOCK));
        assertThat(inScope.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(inScope.getExplanationCodes()).contains("MARGIN_BELOW_FLOOR");
    }

    @Test
    @DisplayName("owner decision 2 end to end: a real HARDWARE catalog product at 20% margin is not routed")
    void hardwareProductIsNotRouted() throws Exception {
        seatCost.set("32.00"); // net 40.00 -> margin 0.2000, as mock cost basis v1 puts HARDWARE at list
        seatType.set(ProductType.HARDWARE);
        PricingResult hardware = executeFlat(service(MarginSource.COST_BASIS, fakeLookup, CLOCK));

        assertThat(hardware.getApprovalTier()).isNull();
        assertThat(hardware.getApprovalState()).isEqualTo("APPROVED");
        assertThat(hardware.getExplanationCodes()).noneMatch(code -> code.startsWith("MARGIN_"));
        LineMargin margin = (LineMargin) hardware.getLineResults().getFirst().getMetadata().get("margin");
        assertThat(margin.getMarginFraction()).isEqualByComparingTo("0.2000");
        assertThat(hardware.getLineResults().getFirst().getMetadata().get("marginFloor")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("productType", "HARDWARE").containsEntry("floorApplies", false);
    }

    @Test
    @DisplayName("a caller cannot exempt a SaaS line from the floor by labelling its line item HARDWARE")
    void callerLabelDoesNotExempt() throws Exception {
        seatCost.set("32.00");
        stub(fixture("ramp/ac-02-quantity-named-seat.json"));
        PricingContext request = PricingContext.builder().customerExternalId("CUST-RAMP-02").quoteExternalId("Q-FLAT-2")
                .region("NA").currency("USD").durationInMonths(12).subscriptionType("NEW")
                .lineItems(List.of(com.opencrm.pricing.waterfall.PricingLineRequest.builder()
                        .productExternalId("PROD-SEAT").lineItemType("HARDWARE").quantity(1)
                        .listPriceOverride(new BigDecimal("40.00")).build())).build();
        PricingResult result = service(MarginSource.COST_BASIS, fakeLookup, CLOCK).execute(request);
        assertThat(result.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(result.getExplanationCodes()).contains("MARGIN_BELOW_FLOOR");
    }

    @Test
    @DisplayName("replay window: placeholder executions of the same quote cannot push the cost-basis row out")
    void placeholderRowsDoNotFillReplayWindow() throws Exception {
        PricingResult first = execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");
        PricingExecutionService placeholder = service(MarginSource.PLACEHOLDER, fakeLookup, CLOCK);
        for (int i = 0; i < 25; i++) {
            execute(placeholder, "ramp/ac-09-replay.json");
        }
        assertThat(audits.size()).isEqualTo(26);

        seatCost.set("30.00");
        seatVersion.set(2L);
        PricingResult replay = execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");

        JsonNode trace = MAPPER.readTree(audits.getFirst().getWaterfallTrace()).get("margin");
        assertThat(trace.get("replayedFromAuditId").asText()).isEqualTo("audit-1");
        assertThat(replay.getFinancialMetrics().getMarginFraction())
                .isEqualByComparingTo(first.getFinancialMetrics().getMarginFraction());
    }

    @Test
    @DisplayName("the cost-basis trace is a compact object starting with the margin prefix the replay query filters on")
    void tracePrefix() throws Exception {
        execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");
        assertThat(audits.getFirst().getWaterfallTrace()).startsWith(MarginStage.TRACE_PREFIX);
    }

    private PricingResult executeFlat(PricingExecutionService service) throws Exception {
        stub(fixture("ramp/ac-02-quantity-named-seat.json"));
        PricingContext request = PricingContext.builder().customerExternalId("CUST-RAMP-02").quoteExternalId("Q-FLAT-1")
                .region("NA").currency("USD").durationInMonths(12).subscriptionType("NEW")
                .lineItems(List.of(com.opencrm.pricing.waterfall.PricingLineRequest.builder()
                        .productExternalId("PROD-SEAT").lineItemType("SUBSCRIPTION").quantity(1)
                        .listPriceOverride(new BigDecimal("40.00")).build())).build();
        return service.execute(request);
    }

    // ---- replay ----

    @Test
    @DisplayName("replay: an already-priced quote returns its original cost and margin, not the latest cost basis")
    void replayReturnsOriginalCost() throws Exception {
        PricingResult first = execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK),
                "ramp/ac-09-replay.json");

        seatCost.set("30.00");
        seatVersion.set(2L);
        int lookupsBeforeReplay = lookups.get();
        Clock later = Clock.offset(CLOCK, Duration.ofDays(120));
        PricingResult replay = execute(service(MarginSource.COST_BASIS, fakeLookup, later),
                "ramp/ac-09-replay.json");

        // The cost comes from the audit trace persisted with the priced result, never from the lookup.
        assertThat(lookups.get()).isEqualTo(lookupsBeforeReplay);
        assertThat(replay.getFinancialMetrics().getMarginFraction())
                .isEqualByComparingTo(first.getFinancialMetrics().getMarginFraction());
        LineMargin replayed = (LineMargin) replay.getLineResults().getFirst().getMetadata().get("margin");
        assertThat(replayed.getPeriods()).extracting(p -> p.getUnitCost().getVersion()).containsOnly(1L);
        assertThat(replayed.getPeriods()).extracting(p -> p.getUnitCost().getUnitCost().toPlainString())
                .containsOnly("10.48");
        JsonNode trace = MAPPER.readTree(audits.getFirst().getWaterfallTrace()).get("margin");
        // A higher cost version (v2, 30.00) landed on the same effective date: the replay still pins v1, with its
        // product, component amount and effective date, in both the result and the new audit row.
        for (JsonNode replayedPeriod : trace.at("/lines/0/periods")) {
            JsonNode pinned = replayedPeriod.get("unitCost");
            assertThat(pinned.get("productExternalId").asText()).isEqualTo("PROD-SEAT");
            assertThat(pinned.get("version").asLong()).isEqualTo(1L);
            assertThat(pinned.get("effectiveFrom").asText()).isEqualTo("2026-10-01");
            assertThat(pinned.get("components").get("DIRECT").decimalValue()).isEqualByComparingTo("10.48");
        }
        assertThat(trace.get("replayedFromAuditId").asText()).isEqualTo("audit-1");
        assertThat(trace.get("costBasisAsOf").asText()).isEqualTo("2026-10-15");
    }

    @Test
    @DisplayName("M1: a missing cost is not pinned; after the cost lands, re-executing the same input gives a real margin")
    void missingCostIsNotPinned() throws Exception {
        AtomicReference<Boolean> loaded = new AtomicReference<>(false);
        CostBasisLookup lookup = (product, effectiveOn, pricedOn) -> loaded.get()
                ? fakeLookup.find(product, effectiveOn, pricedOn) : Optional.empty();
        PricingResult missing = execute(service(MarginSource.COST_BASIS, lookup, CLOCK),
                "ramp/ac-02-quantity-named-seat.json");
        assertThat(missing.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(missing.getFinancialMetrics().getMarginFraction()).isNull();

        loaded.set(true);
        PricingResult priced = execute(service(MarginSource.COST_BASIS, lookup, CLOCK),
                "ramp/ac-02-quantity-named-seat.json");

        assertThat(priced.getFinancialMetrics().getMarginFraction()).isEqualByComparingTo("0.7217");
        assertThat(priced.getExplanationCodes()).noneMatch(code -> code.startsWith("MARGIN_"));
        assertThat(MAPPER.readTree(audits.getFirst().getWaterfallTrace()).get("margin").has("replayedFromAuditId"))
                .isFalse();
    }

    @Test
    @DisplayName("M1: an October 2026 pricing re-executed on 2027-04-01 is not replayed: its cost is stale, so it fails closed")
    void staleReplayFailsClosed() throws Exception {
        CostBasisLookup honoursStaleness = (product, effectiveOn, pricedOn) ->
                CostBasisStaleness.isStale(LocalDate.of(2026, 10, 1), pricedOn)
                        ? Optional.empty() : fakeLookup.find(product, effectiveOn, pricedOn);
        PricingResult october = execute(service(MarginSource.COST_BASIS, honoursStaleness, CLOCK),
                "ramp/ac-09-replay.json");
        assertThat(october.getFinancialMetrics().getMarginFraction()).isNotNull();

        Clock april = Clock.fixed(LocalDate.of(2027, 4, 1).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        PricingResult reexecuted = execute(service(MarginSource.COST_BASIS, honoursStaleness, april),
                "ramp/ac-09-replay.json");

        assertThat(reexecuted.getFinancialMetrics().getMarginFraction()).isNull();
        assertThat(reexecuted.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(reexecuted.getExplanationCodes()).contains("MARGIN_COST_MISSING: PROD-SEAT");
        JsonNode margin = MAPPER.readTree(audits.getFirst().getWaterfallTrace()).get("margin");
        assertThat(margin.has("replayedFromAuditId")).isFalse();
        assertThat(margin.get("costBasisAsOf").asText()).isEqualTo("2027-04-01");
    }

    @Test
    @DisplayName("DRG-311: a trace replay judges cost-basis margin on the recorded date, so April replays October unchanged")
    void traceReplayUsesRecordedDateForMargin() throws Exception {
        CostBasisLookup honoursStaleness = (product, effectiveOn, pricedOn) ->
                CostBasisStaleness.isStale(LocalDate.of(2026, 10, 1), pricedOn)
                        ? Optional.empty() : fakeLookup.find(product, effectiveOn, pricedOn);
        PricingExecutionService october = service(MarginSource.COST_BASIS, honoursStaleness, CLOCK);
        october.setClock(CLOCK);
        PricingResult original = execute(october, "ramp/ac-09-replay.json");
        assertThat(original.getFinancialMetrics().getMarginFraction()).isNotNull();
        com.opencrm.pricing.execution.trace.CalculationTrace trace =
                new com.opencrm.pricing.execution.trace.CalculationTraceCodec(MAPPER)
                        .decode(audits.getFirst().getCalculationTrace());
        int auditsBefore = audits.size();

        // Both the service and the evaluator clocks now read 2027-04-01, past the October cost's freshness.
        Clock april = Clock.fixed(LocalDate.of(2027, 4, 1).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        PricingExecutionService later = service(MarginSource.COST_BASIS, honoursStaleness, april);
        later.setClock(april);
        PricingResult replayed = later.replay(trace).result();

        assertThat(replayed.getFinancialMetrics().getMarginFraction())
                .isEqualByComparingTo(original.getFinancialMetrics().getMarginFraction());
        assertThat(replayed.getExplanationCodes()).noneMatch(code -> code.startsWith("MARGIN_COST_MISSING"));
        assertThat(replayed.getApprovalTier()).isEqualTo(original.getApprovalTier());
        assertThat(audits).hasSize(auditsBefore);
    }

    @Test
    @DisplayName("m2: the replay search reads only the bounded query, never every audit row of the quote")
    void replaySearchIsBounded() throws Exception {
        execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");
        execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");

        verify(auditLogRepository, atLeastOnce())
                .findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc("Q-RAMP-09", "{\"margin\":");
        verify(auditLogRepository, never()).findByQuoteExternalIdOrderByExecutedAtDesc(anyString());
    }

    @Test
    @DisplayName("replay pin is by identical input: a changed request is priced on the current cost basis")
    void changedInputUsesCurrentCost() throws Exception {
        execute(service(MarginSource.COST_BASIS, fakeLookup, CLOCK), "ramp/ac-09-replay.json");
        seatCost.set("30.00");
        seatVersion.set(2L);

        JsonNode root = fixture("ramp/ac-09-replay.json");
        stub(root);
        PricingContext changed = MAPPER.treeToValue(root.get("request"), PricingContext.class);
        changed.getLineItems().getFirst().getSchedule().forEach(step -> step.setQuantity(60));
        changed.getLineItems().getFirst().setQuantity(60);
        PricingResult repriced = service(MarginSource.COST_BASIS, fakeLookup, CLOCK).execute(changed);

        LineMargin line = (LineMargin) repriced.getLineResults().getFirst().getMetadata().get("margin");
        assertThat(line.getPeriods()).extracting(p -> p.getUnitCost().getVersion()).containsOnly(2L);
        assertThat(MAPPER.readTree(audits.getFirst().getWaterfallTrace()).get("margin").has("replayedFromAuditId"))
                .isFalse();
    }

    @Test
    @DisplayName("simulate in cost-basis mode derives margin without persisting an audit")
    void simulateDoesNotPersist() throws Exception {
        JsonNode root = fixture("ramp/ac-02-quantity-named-seat.json");
        stub(root);
        PricingContext request = MAPPER.treeToValue(root.get("request"), PricingContext.class);
        PricingResult result = service(MarginSource.COST_BASIS, fakeLookup, CLOCK).simulate(request);
        assertThat(result.getFinancialMetrics().getMarginFraction()).isEqualByComparingTo("0.7217");
        assertThat(audits).isEmpty();
    }

    // ---- helpers ----

    private PricingResult execute(PricingExecutionService service, String fixture) throws Exception {
        JsonNode root = fixture(fixture);
        stub(root);
        return service.execute(MAPPER.treeToValue(root.get("request"), PricingContext.class));
    }

    private static ObjectNode tree(PricingResult result) {
        ObjectNode node = MAPPER.valueToTree(result);
        node.remove("executionTimeMs");
        return node;
    }

    private void stub(JsonNode root) {
        JsonNode stubs = root.get("stubs");
        JsonNode customerNode = stubs.get("customer");
        Customer customer = Customer.builder()
                .externalId(customerNode.get("externalId").asText())
                .name(customerNode.get("name").asText())
                .region(CustomerRegion.valueOf(customerNode.get("region").asText()))
                .churnScore(customerNode.get("churnScore").asInt())
                .build();
        when(customerRepository.findByExternalIdAndDeletedFalse(customer.getExternalId()))
                .thenReturn(Optional.of(customer));
        Map<String, ProductEntryResolveDto> entries = new HashMap<>();
        JsonNode entriesNode = stubs.get("priceBookEntries");
        if (entriesNode != null) {
            Iterator<Map.Entry<String, JsonNode>> fields = entriesNode.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                entries.put(field.getKey(), ProductEntryResolveDto.builder()
                        .entryMatched(field.getValue().path("entryMatched").asBoolean(true))
                        .listPrice(field.getValue().get("listPrice") == null ? null
                                : field.getValue().get("listPrice").decimalValue())
                        .currency("USD").build());
            }
        }
        when(priceBookResolutionClient.resolveBatch(anyString(), anyList()))
                .thenReturn(ResolveBatchResponse.builder().priceBookId(1L).entries(entries)
                        .priceBookCurrency("USD").build());
        when(productRepository.findByExternalIdInAndDeletedFalse(anyCollection())).thenReturn(
                entries.containsKey("PROD-SEAT") ? List.of(PricingProduct.builder().externalId("PROD-SEAT")
                        .productType(seatType.get()).currency("USD")
                        .listPrice(entries.get("PROD-SEAT").getListPrice()).build()) : List.of());
    }

    private void stubGolden(JsonNode stubs) {
        JsonNode customerNode = stubs.get("customer");
        Customer customer = Customer.builder()
                .externalId(customerNode.get("externalId").asText())
                .name(customerNode.get("name").asText())
                .region(CustomerRegion.valueOf(customerNode.get("region").asText()))
                .churnScore(customerNode.get("churnScore").asInt())
                .build();
        when(customerRepository.findByExternalIdAndDeletedFalse(customer.getExternalId()))
                .thenReturn(Optional.of(customer));
        Map<String, ProductEntryResolveDto> entries = new HashMap<>();
        JsonNode entriesNode = stubs.get("priceBookEntries");
        if (entriesNode != null && entriesNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = entriesNode.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                entries.put(field.getKey(), ProductEntryResolveDto.builder()
                        .entryMatched(value.path("entryMatched").asBoolean(true))
                        .listPrice(value.get("listPrice") == null || value.get("listPrice").isNull()
                                ? null : value.get("listPrice").decimalValue())
                        .currency(value.path("currency").asText("USD"))
                        .build());
            }
        }
        when(priceBookResolutionClient.resolveBatch(anyString(), anyList()))
                .thenReturn(ResolveBatchResponse.builder().priceBookId(1L).priceBookCurrency("USD")
                        .entries(entries).build());
    }

    private static RuleSetRepository goldenRuleSets() {
        RuleSetRepository ruleSetRepository = mock(RuleSetRepository.class);
        when(ruleSetRepository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(new ArrayList<>());
        return ruleSetRepository;
    }

    /** As {@link PricingExecuteGoldenFixtureTest}: the fields the goldens do not record. */
    private static void stripGoldenNoise(ObjectNode actual) {
        actual.remove("executionTimeMs");
        actual.remove("errorMessage");
        actual.remove("approvalTier");
        JsonNode lines = actual.get("lineResults");
        if (lines != null && lines.isArray()) {
            for (JsonNode line : lines) {
                if (line instanceof ObjectNode objectNode) {
                    objectNode.remove("explanationCodes");
                    objectNode.remove("metadata");
                }
            }
        }
        if (actual.get("waterfall") instanceof ObjectNode waterfallNode) {
            waterfallNode.remove("explanationCodes");
        }
        JsonNode explanationCodes = actual.get("explanationCodes");
        if (explanationCodes != null && explanationCodes.isArray() && explanationCodes.isEmpty()) {
            actual.remove("explanationCodes");
        }
    }

    private static void normalizeNumbers(JsonNode node) {
        if (node instanceof ObjectNode objectNode) {
            List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
            objectNode.properties().forEach(entries::add);
            for (Map.Entry<String, JsonNode> entry : entries) {
                if (entry.getValue().isNumber()) {
                    objectNode.set(entry.getKey(), MAPPER.getNodeFactory().numberNode(entry.getValue().decimalValue()));
                } else {
                    normalizeNumbers(entry.getValue());
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (int i = 0; i < arrayNode.size(); i++) {
                if (arrayNode.get(i).isNumber()) {
                    arrayNode.set(i, MAPPER.getNodeFactory().numberNode(arrayNode.get(i).decimalValue()));
                } else {
                    normalizeNumbers(arrayNode.get(i));
                }
            }
        }
    }

    private static JsonNode fixture(String name) throws Exception {
        try (InputStream in = PricingMarginExecutionTest.class.getResourceAsStream("/fixtures/pricing/" + name)) {
            return MAPPER.readTree(in);
        }
    }
}
