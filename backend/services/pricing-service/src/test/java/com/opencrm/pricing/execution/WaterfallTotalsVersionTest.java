package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.pricing.RampPriceBasis;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.managed.Decision;
import com.opencrm.pricing.managed.PolicyCompiler;
import com.opencrm.pricing.managed.PolicyDefinition;
import com.opencrm.pricing.managed.PolicyRegistry;
import com.opencrm.pricing.managed.PolicyRevision;
import com.opencrm.pricing.managed.Tier;
import com.opencrm.pricing.pooling.PoolLine;
import com.opencrm.pricing.pooling.PoolSchedule;
import com.opencrm.pricing.pooling.PoolingProperties;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.PricingProcedureDto;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.ProcedureStatus;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductCategory;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.ramp.RampPricingProperties;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationWindowProperties;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.opencrm.pricing.procedure.ProcedureStageType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("unit")
class WaterfallTotalsVersionTest {
    private static final String SETTING = "opencrm.pricing.waterfall.totals-version";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final CalculationTraceCodec CODEC = new CalculationTraceCodec(MAPPER);

    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final PricingProductRepository products = mock(PricingProductRepository.class);
    private final PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final RuleSetRepository sets = mock(RuleSetRepository.class);
    private final RuleRepository rules = mock(RuleRepository.class);
    private final MigrationCreditConsumptionLedger ledger = mock(MigrationCreditConsumptionLedger.class);
    private final List<PricingAuditLog> saved = new ArrayList<>();

    @BeforeEach
    void wireQuote() {
        when(customers.findByExternalIdAndDeletedFalse("customer"))
                .thenReturn(Optional.of(Customer.builder().externalId("customer")
                        .segment(CustomerSegment.SMB).region(CustomerRegion.NA).build()));
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().entries(Map.of()).build());
        when(audits.save(any())).thenAnswer(call -> {
            PricingAuditLog audit = call.getArgument(0);
            saved.add(audit);
            return audit;
        });
    }

    private PricingExecutionService newEngine() {
        var service = new PricingExecutionService(customers, products, sets, rules,
                books, audits, new PricingContextValidator(), new MetricsCalculator(),
                MAPPER, new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        service.setMigrationCreditConsumptionLedger(ledger);
        service.setClock(CLOCK);
        return service;
    }

    private PricingExecutionService configuredEngine(String version) {
        try (var context = new AnnotationConfigApplicationContext()) {
            var environment = new MockEnvironment();
            if (version != null) environment.setProperty(SETTING, version);
            context.setEnvironment(environment);
            context.registerBean(Clock.class, () -> CLOCK);
            context.registerBean(QuantityPooling.class, () -> mock(QuantityPooling.class));
            context.registerBean(PolicyRegistry.class, () -> mock(PolicyRegistry.class));
            context.registerBean(PolicyCompiler.class, () -> mock(PolicyCompiler.class));
            context.registerBean(CostBasisMarginEvaluator.class, () -> mock(CostBasisMarginEvaluator.class));
            context.register(MarginProperties.class, MigrationWindowProperties.class, RampPricingProperties.class);
            context.registerBean(PricingExecutionService.class, this::newEngine);
            context.refresh();
            return context.getBean(PricingExecutionService.class);
        }
    }

    private static PricingLineRequest flatLine(String sku, int quantity, String list) {
        return PricingLineRequest.builder().productExternalId(sku).lineItemType("SAAS_SEAT_NAMED")
                .quantity(quantity).listPriceOverride(new BigDecimal(list)).build();
    }

    private static PricingContext quoteOf(PricingLineRequest... lines) {
        return PricingContext.builder().customerExternalId("customer").quoteExternalId("quote").region("NA")
                .subscriptionType("NEW").currency("USD").durationInMonths(12).lineItems(List.of(lines)).build();
    }

    private static void assertAggregates(PricingResult result, String expected) {
        var waterfall = result.getWaterfall();
        assertThat(waterfall.getListPrice()).isEqualByComparingTo(expected);
        assertThat(waterfall.getBasePrice()).isEqualByComparingTo(expected);
        for (var type : List.of(WaterfallStepType.LIST_PRICE, WaterfallStepType.BASE_PRICE)) {
            assertThat(waterfall.getSteps()).filteredOn(step -> step.getStepType() == type && step.getLineIndex() == null)
                    .singleElement().satisfies(step -> {
                        assertThat(step.getAmount()).isEqualByComparingTo(expected);
                        assertThat(step.getRunningTotal()).isEqualByComparingTo(expected);
                    });
        }
    }

    private CalculationTrace capturedTrace(int version) {
        var audit = saved.getLast();
        assertThat(audit.getTraceEncoding()).isEqualTo("gzip+json/v1");
        assertThat(audit.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
        var trace = CODEC.decode(audit.getCalculationTrace());
        assertThat(trace.traceVersion()).isEqualTo(version);
        assertThat(trace.header().traceVersion()).isEqualTo(version);
        return trace;
    }

    @ParameterizedTest
    @CsvSource({",1,330.00", "v1,1,330.00", "v2,2,740.00"})
    void startupSelectsExactVersion(String setting, int version, String expected) {
        var quote = quoteOf(flatLine("A", 2, "250.00"), flatLine("B", 3, "80.00"));
        var result = configuredEngine(setting).execute(quote);
        assertAggregates(result, expected);
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("740.00");
        assertThat(saved).hasSize(1);
        assertAggregates(capturedTrace(version).result(), expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "v3", "V2", "v1 ", " v2", "2", "#{'v2'}"})
    void badVersionStopsStartup(String setting) {
        assertThatThrownBy(() -> configuredEngine(setting)).isInstanceOf(BeanCreationException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class).hasStackTraceContaining(SETTING);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 3, Integer.MAX_VALUE})
    void typedVersionRejectedBeforeZone(int version) {
        var service = newEngine();
        var trace = new CalculationTrace(version, null, null, null, CLOCK.instant(), "invalid-zone",
                quoteOf(flatLine("A", 2, "250")), null, Map.of(), PricingResult.builder().build());
        assertThatThrownBy(() -> service.replay(trace)).isInstanceOfSatisfying(BusinessException.class, error -> {
            assertThat(error.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(error.getErrorCode()).isEqualTo("TRACE_NOT_REPLAYABLE");
        });
        verifyNoInteractions(customers, books, audits);
    }

    @Test
    void directDefaultsAndSpoofing() {
        var quote = quoteOf(flatLine("A", 3, "200"));
        var spoof = Map.<String, Object>of(SETTING, "v2", "traceVersion", 2, "totalsVersion", "v2");
        quote.setMetadata(spoof);
        quote.getLineItems().getFirst().setMetadata(spoof);
        var request = new MockHttpServletRequest();
        request.addHeader(SETTING, "v2");
        request.addHeader("X-Waterfall-Totals-Version", "v2");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertAggregates(newEngine().execute(quote), "200");
            capturedTrace(1);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @ParameterizedTest
    @CsvSource({"1,100.00,FLAT,100.00,100.00", "7,0,FLAT,0,0", "9,0.005,FLAT,0.045,0.05",
            "3,200.00,PROMOTION,600.00,525.00"})
    void exactExtensionAndFinancialFields(int qty, String list, String model, String extended, String net)
            throws Exception {
        // Use the same rule as the 011-FLAT recording so net rounds to cents independently of list.
        try (var in = getClass().getResourceAsStream("/fixtures/pricing/replay/recorded-rules.drl")) {
            var rule = Rule.builder().id(1L).name("Recorded").priority(100)
                    .content(new String(in.readAllBytes(), StandardCharsets.UTF_8)).build();
            when(sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                    .thenReturn(List.of(RuleSet.builder().id(1L).name("Recorded").build()));
            when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                    .thenReturn(List.of(rule));
        }
        var line = flatLine("A", qty, list);
        line.setMetadata(Map.of("model", model));
        var legacy = newEngine().simulate(quoteOf(line));
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        var result = service.execute(quoteOf(line));
        assertAggregates(legacy, list);
        assertAggregates(result, extended);
        assertAggregates(capturedTrace(2).result(), extended);
        assertThat(result.getLineResults().getFirst().getListPrice()).isEqualByComparingTo(list);
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo(net);
        // Compare every serialized field with a fixed clock, allowing only these six numeric changes.
        var expected = legacy.getWaterfall();
        var total = new BigDecimal(extended);
        expected.setListPrice(total);
        expected.setBasePrice(total);
        expected.getSteps().stream().filter(step -> step.getLineIndex() == null
                        && (step.getStepType() == WaterfallStepType.LIST_PRICE
                        || step.getStepType() == WaterfallStepType.BASE_PRICE))
                .forEach(step -> {
                    step.setAmount(total);
                    step.setRunningTotal(total);
                });
        assertThat(MAPPER.writeValueAsString(result)).isEqualTo(MAPPER.writeValueAsString(legacy));
    }

    @Test
    void executionAndSimulationOverloads() {
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        var quote = quoteOf(flatLine("A", 3, "200"));
        quote.setMetadata(Map.of(SETTING, "v1", "traceVersion", 1));
        var contract = Map.of("A", ContractedUnitPrice.ofFinal(new BigDecimal("125"), "agreed"));
        assertAggregates(service.simulate(quote), "600");
        assertAggregates(service.simulate(quote, null), "600");
        assertAggregates(service.simulate(quote, null, contract), "600");
        var bulk = service.simulateBulk(List.of(quote, quoteOf(flatLine("B", 7, "4"))));
        assertAggregates(bulk.getResults().getFirst(), "600");
        assertAggregates(bulk.getResults().getLast(), "28");
        verifyNoInteractions(audits);
        assertAggregates(service.execute(quote, null), "600");
        capturedTrace(2);
        assertAggregates(service.execute(quote, null, contract), "600");
        capturedTrace(2);
        var result = service.execute(quote, null, contract, "configuration");
        assertAggregates(result, "600");
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("375");
        var line = result.getLineResults().getFirst();
        assertThat(line.getListPrice()).isEqualByComparingTo("200");
        assertThat(line.getUnitPrice()).isEqualByComparingTo("125");
        assertThat(capturedTrace(2).configHash()).isEqualTo("configuration");
        assertThat(saved).hasSize(3);
        verifyNoInteractions(ledger);
    }

    @Test
    void liveAndReplayDoNotLeak() throws Exception {
        var legacy = newEngine();
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        legacy.execute(quoteOf(flatLine("A", 3, "200")));
        var v1 = capturedTrace(1);
        service.execute(quoteOf(flatLine("A", 3, "200")));
        var v2 = capturedTrace(2);
        assertAggregates(legacy.replay(v2).result(), "600");
        assertAggregates(service.replay(v1).result(), "200");
        // Hold all three calls inside pricing simultaneously on a single opt-in service.
        var barrier = new CyclicBarrier(3);
        when(customers.findByExternalIdAndDeletedFalse("customer")).thenAnswer(call -> {
            barrier.await(10, TimeUnit.SECONDS);
            return Optional.of(Customer.builder().externalId("customer").build());
        });
        try (var pool = Executors.newFixedThreadPool(3)) {
            var replayOne = pool.submit(() -> service.replay(v1).result());
            var replayTwo = pool.submit(() -> service.replay(v2).result());
            var live = pool.submit(() -> service.simulate(quoteOf(flatLine("A", 3, "200"))));
            assertAggregates(replayOne.get(), "200");
            assertAggregates(replayTwo.get(), "600");
            assertAggregates(live.get(), "600");
        }
        verify(books, times(3)).resolveBatch(any(), any());
        assertThat(saved).hasSize(2);
        verifyNoInteractions(ledger);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void overflowKeepsEffectiveVersion(int version) {
        assertThat(CalculationTrace.CURRENT_VERSION).isOne();
        assertThat(CalculationTrace.LATEST_SUPPORTED_VERSION).isEqualTo(2);
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v" + version);
        var quote = quoteOf(flatLine("A", 3, "200"));
        byte[] payload = new byte[8192];
        new Random(1082).nextBytes(payload);
        quote.setMetadata(Map.of("padding", Base64.getEncoder().encodeToString(payload)));
        service.execute(quote);
        var full = capturedTrace(version);
        service.setMaxTraceCompressedBytes(CalculationTraceCodec.MIN_MAX_COMPRESSED_BYTES);
        service.execute(quote);
        assertThat(saved).hasSize(2);
        var row = saved.getLast();
        assertThat(row.getTraceStatus()).isEqualTo(TraceStatus.OVERFLOW);
        assertThat(row.getTraceEncoding()).isEqualTo("gzip+json/v1");
        assertThat(CODEC.decode(row.getCalculationTrace())).isEqualTo(full.header());
        assertThat(row.getTraceSha256()).isNotBlank().isEqualTo(saved.getFirst().getTraceSha256());
        assertThat(row.getTraceUncompressedBytes()).isEqualTo(saved.getFirst().getTraceUncompressedBytes());
    }

    private static void jwtCaller(String tenant, String role) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject("actor").claim("tid", tenant);
        if ("Internal.Invoke".equals(role)) jwt.claim("azp", "quote-app");
        else jwt.claim("oid", "actor").claim("scp", "api.access");
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build(),
                List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role)))));
    }

    @Test
    void settlementKeepsAuthorization() {
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        var quote = quoteOf(flatLine("A", 3, "200"));
        try {
            jwtCaller("v1", "CPQ.User");
            assertAggregates(service.simulate(quote), "600");
            assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(quote))
                    .isInstanceOfSatisfying(BusinessException.class, error -> {
                        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(error.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_SETTLEMENT_FORBIDDEN);
                    });
            verifyNoInteractions(audits, ledger);
            jwtCaller("v2", "Admin");
            var legacy = newEngine().executeAndSettleMigrationCredits(quote);
            assertAggregates(legacy, "200");
            capturedTrace(1);
            var result = service.executeAndSettleMigrationCredits(quote, null, Map.of(), "settle");
            assertAggregates(result, "600");
            assertThat(result.getWaterfall().getNetPrice()).isEqualTo(legacy.getWaterfall().getNetPrice());
            assertThat(capturedTrace(2).configHash()).isEqualTo("settle");
            assertThat(saved).hasSize(2);
            verifyNoInteractions(ledger);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void managedAndPreviewStayLegacy() {
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        var quote = quoteOf(flatLine("A", 500, "100.00"));
        var unmanaged = service.execute(quote);
        assertAggregates(unmanaged, "50000");
        capturedTrace(2);
        var registry = mock(PolicyRegistry.class);
        var compiler = new PolicyCompiler(new CurrencyRounding(RoundingMode.HALF_UP));
        var date = LocalDate.now(CLOCK);
        var policy = new PolicyDefinition("SEAT_POLICY", "Seats", date, date.plusYears(1),
                "NA", "SMB", "NEW", List.of(new Decision("VOLUME", "Volume", 10, "DISC_VOLUME_NAMED_SEAT",
                "SAAS_SEAT_NAMED", 12, List.of(new Tier(500, "PERCENT_OFF", BigDecimal.valueOf(12))),
                null, null, "EXCLUSIVE", null)));
        var revision = new PolicyRevision(42L, 3, "PUBLISHED", policy, compiler.digest(policy), "author", null, List.of());
        // A trusted preview is excluded even if the compiler emits no attribution.
        service.setManagedPolicy(registry, mock(PolicyCompiler.class));
        var unstamped = service.comparePolicy(quote, revision);
        assertAggregates(unstamped.baseline(), "50000");
        assertAggregates(unstamped.candidate(), "100");
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        var preview = service.comparePolicy(quote, revision);
        assertThat(preview.matched()).isTrue();
        assertThat(preview.baseline()).isEqualTo(unmanaged);
        assertAggregates(preview.candidate(), "50000");
        assertThat(preview.candidate().getWaterfall().getNetPrice()).isEqualByComparingTo("44000");
        assertThat(saved).hasSize(1);

        when(registry.resolve(date, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision));
        var managed = service.execute(quote);
        assertThat(managed).isEqualTo(preview.candidate());
        capturedTrace(1);
        var contract = Map.of("A", ContractedUnitPrice.ofFinal(new BigDecimal("80"), "contract"));
        var skipped = service.execute(quote, null, contract);
        assertAggregates(skipped, "50000");
        assertThat(skipped.getLineResults().getFirst().getMetadata()).containsEntry("policySkipReason", "CONTRACT");
        capturedTrace(1);
        assertThat(saved).hasSize(3);
        verifyNoInteractions(ledger);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void scheduledQuotesStayLegacy(boolean mixed) {
        var ramp = flatLine("A", 3, "200");
        ramp.setBillingFrequency("MONTHLY");
        ramp.setSchedule(List.of(RampStep.builder().sequence(1).startMonth(1).months(12).quantity(7)
                .priceBasis(RampPriceBasis.ABSOLUTE).unitPrice(new BigDecimal("160")).build()));
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("A").productType(ProductType.SAAS_SEAT_NAMED).build()));
        var quote = mixed ? quoteOf(flatLine("B", 4, "30"), ramp) : quoteOf(ramp);
        var legacy = newEngine();
        legacy.setRampEnabled(true);
        var service = newEngine();
        service.setRampEnabled(true);
        service.applyWaterfallTotalsVersion("v2");
        var before = legacy.simulate(quote);
        var result = service.execute(quote);
        assertThat(result).isEqualTo(before);
        assertAggregates(result, mixed ? "230" : "200");
        assertThat(result.getLineResults().getLast().getPricedPeriods().getFirst().getQuantity()).isEqualTo(7);
        capturedTrace(1);
        assertThat(saved).hasSize(1);
    }

    @Test
    void poolingAndIncompletePool() {
        var date = LocalDate.now(CLOCK);
        var properties = new PoolingProperties();
        properties.setEnabled(true);
        properties.setQuoteClientId("quote-app");
        properties.setSchedules(List.of(PoolSchedule.builder().tenantId("tenant").account("customer").channel("DIRECT")
                .currency("USD").region("NA").version("seats-v1").scope(PoolSchedule.Scope.QUOTE)
                .procedureKey("standard").procedureVersion(3).unit("SEAT")
                .qualifiers(Set.of(ProductCategory.SUBSCRIPTION)).recipients(Set.of(ProductCategory.SUBSCRIPTION))
                .tiers(List.of(new VolumeTier("T100", 100, new BigDecimal(".10"))))
                .ceiling(new BigDecimal(".25")).minimumMargin(new BigDecimal(".15")).build()));
        var procedures = mock(PricingProcedureService.class);
        when(procedures.get("standard", 3)).thenReturn(new PricingProcedureDto(1L, "uuid", "standard", 3,
                "standard", List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE),
                ProcedureStatus.RELEASED, CLOCK.instant()));
        var costs = mock(CostBasisLookup.class);
        when(costs.find("A", date, date)).thenReturn(Optional.of(
                new UnitCost("A", "SEAT", new BigDecimal("5"), "USD", date, 1, Map.of())));
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("A").unitOfMeasure("SEAT").category(ProductCategory.SUBSCRIPTION).build()));
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(7L).priceBookCurrency("USD").entries(Map.of("A", ProductEntryResolveDto.builder()
                        .entryMatched(true).currency("USD").listPrice(BigDecimal.TEN).build())).build());
        var pooling = new QuantityPooling(properties, procedures, mock(ContractedPriceLookup.class),
                costs, new WaterfallExecutor());
        var service = newEngine();
        service.applyWaterfallTotalsVersion("v2");
        service.setQuantityPooling(pooling);
        var legacy = newEngine();
        legacy.setQuantityPooling(pooling);
        var first = PricingLineRequest.builder().productExternalId("A").quantity(60)
                .pool(new PoolLine("1", "seats-v1", "DIRECT", "b", "g", "SEAT", date, date.plusMonths(2))).build();
        var second = PricingLineRequest.builder().productExternalId("A").quantity(50)
                .pool(new PoolLine("2", "seats-v1", "DIRECT", "b", "g", "SEAT", date, date.plusMonths(2))).build();
        var quote = quoteOf(first, second);
        quote.setPricingDate(date);
        quote.setTermStartDate(date);
        try {
            jwtCaller("tenant", "Internal.Invoke");
            var before = legacy.simulate(quote);
            var result = service.execute(quote);
            assertThat(result).isEqualTo(before);
            assertAggregates(result, "1100");
            assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("990");
            assertThat(result.getLineResults()).allSatisfy(line -> assertThat(line.getPool()).isNotNull());
            capturedTrace(1);
            second.setPool(null);
            assertThatThrownBy(() -> service.execute(quote)).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND"));
            assertThat(saved).hasSize(1);
            verifyNoInteractions(ledger);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
