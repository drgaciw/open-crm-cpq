package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.*;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.integration.pricebook.*;
import com.opencrm.pricing.pooling.*;
import com.opencrm.pricing.pooling.PoolSchedule.*;
import com.opencrm.pricing.procedure.*;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.product.*;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.*;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.security.CurrentActor;
import jakarta.validation.Validation;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

import static com.opencrm.pricing.procedure.ProcedureStageType.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class QuantityPoolingTest {
    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final LocalDate FEB = JAN.plusMonths(1);
    private static final LocalDate MAR = FEB.plusMonths(1);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private final PoolingProperties properties = new PoolingProperties();
    private final ContractedPriceLookup contracts = mock(ContractedPriceLookup.class);
    private final CostBasisLookup costs = mock(CostBasisLookup.class);
    private final PricingProcedureService procedures = mock(PricingProcedureService.class);
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
    private final RuleSetRepository sets = mock(RuleSetRepository.class);
    private final RuleRepository rules = mock(RuleRepository.class);
    private final Map<String, ProductEntryResolveDto> entries = new HashMap<>();
    private final Map<String, PricingProduct> products = new HashMap<>();
    private PricingExecutionService execution;
    private PoolSchedule.PoolScheduleBuilder schedule;

    @BeforeEach
    void setup() {
        tenant("tenant-a");
        properties.setQuoteClientId("quote-app");
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("AC")).thenReturn(Optional.of(Customer.builder()
                .externalId("AC").name("AC").region(com.opencrm.pricing.customer.CustomerRegion.NA).build()));
        PricingProductRepository catalog = mock(PricingProductRepository.class);
        when(catalog.findByExternalIdInAndDeletedFalse(any())).thenAnswer(_ -> List.copyOf(products.values()));
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(7L).priceBookCurrency("USD").entries(entries).build());
        product("A", "SEAT", "10");
        product("B", "SEAT", "10");
        when(costs.find(anyString(), any(), any())).thenAnswer(call -> {
            String sku = call.getArgument(0);
            return Optional.of(new UnitCost(sku, products.get(sku).getUnitOfMeasure(), decimal("5"),
                    "USD", JAN, 1, Map.of()));
        });
        when(procedures.get("standard", 3)).thenReturn(new PricingProcedureDto(1L, "uuid", "standard", 3,
                "standard", List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE),
                ProcedureStatus.RELEASED, JAN.atStartOfDay().toInstant(java.time.ZoneOffset.UTC)));
        execution = new PricingExecutionService(customers, catalog, sets, rules, books, audits,
                new PricingContextValidator(), new MetricsCalculator(), JSON,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setQuantityPooling(new QuantityPooling(properties, procedures, contracts, costs, new WaterfallExecutor()));
        properties.setEnabled(true);
        schedule = PoolSchedule.builder().tenantId("tenant-a").account("AC").channel("DIRECT")
                .currency("USD").region("NA").version("seats-v1").scope(Scope.QUOTE)
                .procedureKey("standard").procedureVersion(3).unit("SEAT")
                .qualifiers(Set.of(ProductCategory.SUBSCRIPTION)).recipients(Set.of(ProductCategory.SUBSCRIPTION))
                .tiers(List.of(new VolumeTier("T100", 100, decimal(".10"))));
    }

    private static void assertMiss(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getStatus().value()).isEqualTo(404);
            assertThat(ex.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(ex.getMessage()).isEqualTo("Quote not found");
        });
    }

    @Test
    void customerSelectsChannelAndRegionEvenWhenCheaperSchedulesExist() {
        var a = line("1", "A", 120);
        var request = context(a);
        var direct = schedule.build();
        var partner = schedule.channel("PARTNER").tiers(List.of(new VolumeTier("cheap", 100, decimal(".50")))).build();
        var emea = schedule.channel("DIRECT").region("EMEA").build();
        properties.setSchedules(List.of(direct, partner, emea));
        a.setPool(new PoolLine("1", "seats-v1", "PARTNER", "b", "g", "SEAT", JAN, MAR));
        assertMiss(() -> execution.execute(request));
        a.setPool(new PoolLine("1", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, MAR));
        request.setRegion("EMEA");
        assertMiss(() -> execution.execute(request));
        request.setRegion("NA");
        request.setCustomerExternalId("missing");
        assertMiss(() -> execution.execute(request));
        verifyNoInteractions(audits, books);
    }

    @Test
    void publicRoutesRefuseEvenOnePoolBeforeDispatch() {
        var jwt = Jwt.withTokenValue("fixture").header("alg", "none").subject("seller").claim("tid", "tenant-a").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_CPQ_USER"))));
        var service = mock(PricingExecutionService.class);
        var api = new PricingExecutionController(service, mock(PriceOverridePolicy.class), mock(PricingAuditViews.class));
        var lines = mock(PriceLinesService.class);
        var item = line("1", "A", 1);
        var pooled = context(item);
        var bulk = BulkPricingSimulationRequest.builder().contexts(List.of(context(), pooled)).build();
        var body = new PriceLinesRequest("a".repeat(64), "AC", "USD", 12, JAN, "Q", "NA", JAN, null,
                List.of(new PriceLinesRequest.Line("A", 1, null, null, null, item.getPool())));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> forbidden(() -> api.execute(pooled)),
                () -> forbidden(() -> api.simulate(pooled)),
                () -> forbidden(() -> api.simulateBulk(bulk)),
                () -> forbidden(() -> new PriceLinesController(lines).priceLines(body)),
                () -> forbidden(() -> execution.execute(pooled)));
        verifyNoInteractions(service, lines, audits);
    }

    private static void forbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getStatus().value()).isEqualTo(403));
    }

    @Test
    void windowsAndBoundsFailBeforeAudit() {
        var a = line("1", "A", 1);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertMiss(() -> execution.execute(context(line("x".repeat(129), "A", 1)))),
                () -> assertMiss(() -> execution.execute(context(line("x\n", "A", 1)))),
                () -> assertMiss(() -> execution.execute(context(line("1", "A", Integer.MAX_VALUE)))),
                () -> assertMiss(() -> execution.execute(context(java.util.stream.IntStream.range(0, 501)
                        .mapToObj(i -> line("L" + i, "A", 1)).toArray(PricingLineRequest[]::new)))),
                () -> {
                    a.setPool(new PoolLine("1", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN.minusDays(1), FEB));
                    assertMiss(() -> execution.execute(context(a)));
                },
                () -> {
                    a.setPool(new PoolLine("1", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, JAN.plusMonths(13)));
                    assertMiss(() -> execution.execute(context(a)));
                });
        verifyNoInteractions(audits);
    }

    @Test
    void separateCallsNeverAccumulateQuantities() {
        assertThat(total(price(line("1", "A", 60)))).isEqualByComparingTo("600");
        assertThat(total(price(line("2", "B", 50)))).isEqualByComparingTo("500");
    }

    @Test
    void rejectsExtraCommercialInputsOnTheServiceWire() throws Exception {
        var json = new tools.jackson.databind.ObjectMapper();
        var body = json.writeValueAsString(snapshot("tenant-a", "SEAT"));
        for (String extra : List.of("channel", "unitPrice", "listPriceOverride", "pool")) {
            String header = body.replace("\"tenantId\":", "\"" + extra + "\":\"unexpected\",\"tenantId\":");
            assertThatThrownBy(() -> json.readValue(header, PooledQuote.class)).isInstanceOf(RuntimeException.class);
            String tampered = body.replace("\"lineId\":", "\"" + extra + "\":\"unexpected\",\"lineId\":");
            assertThatThrownBy(() -> json.readValue(tampered, PooledQuote.class)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void dealDeskMaySimulateServerOwnedPoolWithoutQuoteAppHttp() {
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "none").subject("desk").claim("tid", "tenant-a").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_DEAL_DESK"))));
        assertThat(total(price(line("1", "A", 120)))).isEqualByComparingTo("1080");
        forbidden(() -> new PoolExecutionController(execution, properties).execute(snapshot("tenant-a", "SEAT")));
        verifyNoInteractions(audits);
    }

    @Test
    void onlyQuoteAppMayPriceThePersistedSnapshotForItsOwnTenantAndUnit() {
        properties.setSchedules(List.of(schedule.build()));
        var api = new PoolExecutionController(execution, properties);
        var quote = snapshot("tenant-a", "SEAT");
        assertThat(total(api.execute(quote).getData())).isEqualByComparingTo("1080");
        clearInvocations(audits);
        assertMiss(() -> api.execute(snapshot("tenant-a", "PACK")));
        assertMiss(() -> api.execute(snapshot("tenant-b", "SEAT")));
        properties.setQuoteClientId("different-app");
        forbidden(() -> api.execute(quote));
        properties.setQuoteClientId("quote-app");
        var delegated = Jwt.withTokenValue("fixture").header("alg", "none").subject("seller")
                .claim("tid", "tenant-a").claim("azp", "quote-app").claim("scp", "user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(delegated, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_INTERNAL_INVOKE"))));
        forbidden(() -> api.execute(quote));
        verifyNoInteractions(audits);
    }

    private static PooledQuote snapshot(String tenant, String unit) {
        return new PooledQuote(tenant, "Q", "AC", "NA", "USD", JAN, 12, "seats-v1", null, "NEW",
                List.of(new PooledQuote.Line("1", "A", 120, unit, null, "b", "g", JAN, MAR)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void n2Ac1_sixtyPlusFiftyAtTen_pool990_line1100_splitAndReorderInvariant() {
        var a = line("1", "A", 60);
        var b = line("2", "B", 50);
        assertThat(total(price(a, b))).isEqualByComparingTo("990");
        assertThat(total(price(b, line("3", "A", 25), line("1", "A", 35)))).isEqualByComparingTo("990");
        schedule.scope(null);
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
        schedule.scope(Scope.LINE);
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
    }

    @Test
    void n2Ac2_onlyConcurrentCompatibleMembers_countEachIdOnce() {
        var a = line("1", "A", 60);
        var b = line("2", "B", 50);
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "b", "g", "SEAT", MAR, MAR.plusMonths(1)));
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "b", "g", "SEAT", FEB, MAR.plusMonths(1)));
        assertThat(total(price(a, b))).isEqualByComparingTo("990");
        product("B", "PACK", "10");
        assertMiss(() -> price(a, b));
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "b", "g", "PACK", FEB, MAR.plusMonths(1)));
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
        schedule.conversions(Map.of("PACK", decimal("2")));
        b.setQuantity(20);
        assertThat(total(price(a, b))).isEqualByComparingTo("720");
        assertThatThrownBy(() -> price(a, a)).isInstanceOf(BusinessException.class);
    }

    @Test
    void n2Ac2_noTransitiveOverlapAcrossDisjointPeriodsOfSameSku() {
        var early = line("early", "A", 35);
        early.setPool(new PoolLine("early", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, FEB));
        var late = line("late", "A", 35);
        late.setPool(new PoolLine("late", "seats-v1", "DIRECT", "b", "g", "SEAT", FEB, MAR));
        var result = price(late, line("bridge", "B", 40), early);
        assertThat(total(result)).isEqualByComparingTo("1100");
        assertThat(result.getLineResults().get(1).getPool().normalizedQuantity()).isEqualByComparingTo("75");
    }

    @Test
    void n2Ac2_unrelatedAgreementsNeverPool_finalNeedsPermissionAndNeverReceives() {
        contract("A", "deal1", "10");
        contract("B", "deal2", "10");
        var a = line("1", "A", 60);
        var b = line("2", "B", 50);
        var base = new Terms("deal2", Mode.BASE, Set.of("T100"));
        schedule.countFinal(true).terms(Map.of("id-A", new Terms("deal1", Mode.FINAL, Set.of()), "id-B", base));
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
        contract("A", "deal2", "10");
        schedule.countFinal(false).terms(Map.of("id-A", new Terms("deal2", Mode.FINAL, Set.of()), "id-B", base));
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
        schedule.countFinal(true);
        assertThat(total(price(a, b))).isEqualByComparingTo("1050");
    }

    @Test
    void n2Ac2_poolCannotWidenExplicitContractPermissionsOrResolveTwice() {
        execution.setContractedPriceLookup(contracts);
        var terms = new Terms("deal", Mode.BASE, Set.of("T100", "promo"));
        schedule.terms(Map.of("id-A", terms, "id-B", terms))
                .discounts(List.of(new Discount("promo", 1, null, decimal(".20"))));
        when(contracts.find("AC", "A", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "id-A", "AC", "A", "USD", decimal("10"), JAN, null, "deal", null,
                ContractedPriceApplicationMode.FINAL, List.of())));
        when(contracts.find("AC", "B", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "id-B", "AC", "B", "USD", decimal("10"), JAN, null, "deal", null,
                ContractedPriceApplicationMode.BASE, List.of("TIER_VOLUME"))));
        var a = line("1", "A", 60);
        var b = line("2", "B", 50);
        var result = price(a, b);
        verify(contracts).find("AC", "A", "USD", JAN);
        verify(contracts).find("AC", "B", "USD", JAN);
        assertThat(result.getLineResults().getFirst().getPool().reasons()).contains("FINAL");
        assertThat(result.getLineResults().getLast().getPool().members()).containsExactly("2");
        assertThat(total(result)).isEqualByComparingTo("1100");
        schedule.countFinal(true);
        assertThat(total(price(a, b))).isEqualByComparingTo("1050");
    }

    @Test
    void drg1081_disallowedWinnerDoesNotCrowdOutAllowedSibling() {
        when(contracts.find("AC", "A", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "id-A", "AC", "A", "USD", decimal("10"), JAN, null, "deal", null,
                ContractedPriceApplicationMode.BASE, List.of(" SIBLING "))));
        schedule.terms(Map.of("id-A", new Terms("deal", Mode.BASE, Set.of("winner", "sibling"))))
                .discounts(List.of(new Discount("winner", 2, "promo", decimal(".20")),
                        new Discount("sibling", 1, "promo", decimal(".10"))));

        var result = price(line("1", "A", 50));
        assertThat(total(result)).isEqualByComparingTo("450");
        assertThat(result.getLineResults().getFirst().getPool().elements())
                .filteredOn(element -> element.stage() == ADJUSTMENTS)
                .extracting(priceElement -> priceElement.ruleId()).containsExactly("sibling");
    }

    @Test
    void drg1081_missingFirstReplayedPoolEvidenceReportsMismatchInsteadOfNullPointer() {
        var trace = recordedPoolTrace();
        var pooling = mock(QuantityPooling.class);
        when(pooling.policy(any(), any())).thenReturn(schedule.build());
        when(pooling.resolve(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PoolPlan(Map.of(), List.of()));
        execution.setQuantityPooling(pooling);

        assertThatThrownBy(() -> execution.replay(trace))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    @Test
    void drg1081_replayChecksTheSecondRecordedLineHashEvenWhenTheFirstMatches() {
        var trace = recordedPoolTrace();
        var other = price(line("1", "A", 60), line("2", "B", 51));
        trace.result().getLineResults().getLast().setPool(other.getLineResults().getLast().getPool());

        assertThatThrownBy(() -> execution.replay(trace))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    private CalculationTrace recordedPoolTrace() {
        execution.execute(context(line("1", "A", 60), line("2", "B", 50)));
        var capture = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(capture.capture());
        return new CalculationTraceCodec(JSON).decode(capture.getValue().getCalculationTrace());
    }

    @Test
    void n2Ac3_t25_stableMemberEvidenceAndReplayByLineIdWithoutNewLookups() {
        var a = line("z", "A", 60);
        var b = line("a", "B", 50);
        var live = execution.execute(context(a, b));
        var capture = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(capture.capture());
        var trace = new CalculationTraceCodec(JSON).decode(capture.getValue().getCalculationTrace());
        trace.context().setLineItems(List.of(b, a));
        clearInvocations(books, contracts);
        var replay = execution.replay(trace).result();
        verifyNoInteractions(books, contracts);
        assertThat(replay.getLineResults()).containsExactlyElementsOf(live.getLineResults().reversed());
        var evidence = replay.getLineResults().getFirst().getPool();
        assertThat(evidence.lineId()).isEqualTo("a");
        assertThat(evidence.members()).containsExactly("a", "z");
        assertThat(evidence.normalizedQuantity()).isEqualByComparingTo("110");
        assertThat(evidence.version()).isEqualTo("seats-v1");
        assertThat(evidence.tierId()).isEqualTo("T100");
        assertThat(evidence.adjustment()).isEqualByComparingTo("-50");
        assertThat(replay.getLineResults().getLast().getPool().adjustment()).isEqualByComparingTo("-60");
        assertThat(replay.getWaterfall().getListPrice()).isEqualByComparingTo("1100");
        assertThat(JSON.valueToTree(evidence).toString()).doesNotContain("tenant-a", "unitCost", "agreementReference");
    }

    @Test
    void t25_bundleAndGroupScopesAndSeparateQualifyingFamilies() {
        var a = line("1", "A", 60);
        var b = line("2", "B", 50);
        schedule.scope(Scope.BUNDLE);
        assertThat(total(price(a, b))).isEqualByComparingTo("990");
        var controller = new PricingExecutionController(execution, mock(PriceOverridePolicy.class), mock(PricingAuditViews.class));
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "other", "g", "SEAT", JAN, MAR));
        assertThatThrownBy(() -> controller.execute(context(a, b))).isInstanceOf(BusinessException.class);
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "b", "other", "SEAT", JAN, MAR));
        assertThatThrownBy(() -> controller.simulate(context(a, b))).isInstanceOf(BusinessException.class);
        b.setPool(new PoolLine("2", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, MAR));
        verifyNoInteractions(audits);
        schedule.scope(Scope.QUOTE_GROUP);
        assertThat(total(price(a, b))).isEqualByComparingTo("990");
        products.get("A").setCategory(ProductCategory.LICENSE);
        schedule.qualifiers(Set.of(ProductCategory.LICENSE));
        a.setQuantity(100);
        assertThat(total(price(a, b))).isEqualByComparingTo("1450");
        a.setQuantity(60);
        assertThat(total(price(a, b))).isEqualByComparingTo("1100");
    }

    @Test
    void t25_disabledWrongTenantMissingListAndUnreleasedProcedureFailClosed() {
        var a = line("1", "A", 120);
        properties.setEnabled(new PoolingProperties().isEnabled());
        assertThatThrownBy(() -> price(a)).isInstanceOf(BusinessException.class);
        properties.setEnabled(true);
        tenant("tenant-b");
        assertMiss(() -> price(a));
        var request = context(a);
        var tenantA = schedule.build();
        var tenantB = schedule.tenantId("tenant-b").tiers(List.of(new VolumeTier("B", 100, decimal(".20")))).build();
        properties.setSchedules(List.of(tenantA, tenantB));
        assertThat(total(execution.simulate(request))).isEqualByComparingTo("960");
        tenant("tenant-a");
        assertThat(total(execution.simulate(request))).isEqualByComparingTo("1080");
        properties.setSchedules(List.of(tenantB));
        assertMiss(() -> execution.simulate(request));
        schedule.tenantId("tenant-a");
        entries.clear();
        assertThatThrownBy(() -> price(a)).isInstanceOf(BusinessException.class);
        product("A", "SEAT", "10");
        when(procedures.get("standard", 3)).thenReturn(new PricingProcedureDto(1L, "uuid", "standard", 3,
                "standard", List.of(LIST_PRICE, TIER_VOLUME), ProcedureStatus.DRAFT, null));
        assertThatThrownBy(() -> price(a)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(audits);
    }

    @Test
    void a1_t01_t02_final9600_base8832_releasedProcedureResistsResetOnAllPricingPaths() {
        product("A", "SEAT", "100");
        contract("A", "deal", "80");
        when(sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("rules").build()));
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("reset").priority(1).content("""
                        package pooling;
                        import com.opencrm.pricing.waterfall.PricingLineResult;
                        rule "reset to list" when
                          $l : PricingLineResult()
                        then
                          $l.setFinalPrice($l.getListPrice().multiply(java.math.BigDecimal.valueOf(120)));
                          $l.setUnitPrice($l.getListPrice());
                          $l.getMetadata().put("resetAttempted", true);
                        end
                        """).build()));
        schedule.tiers(List.of(new VolumeTier("T100", 100, decimal(".08"))));
        for (Mode mode : Mode.values()) {
            schedule.terms(Map.of("id-A", new Terms("deal", mode, Set.of("T100"))));
            String expected = mode == Mode.FINAL ? "9600" : "8832";
            var a = line("period1", "A", 120);
            clearInvocations(audits);
            var simulated = price(a);
            assertThat(total(simulated)).isEqualByComparingTo(expected);
            assertThat(simulated.getLineResults().getFirst().getMetadata()).containsEntry("resetAttempted", true);
            assertThat(total(execution.simulateBulk(List.of(context(a))).getResults().getFirst()))
                    .isEqualByComparingTo(expected);
            verifyNoInteractions(audits);
            assertThat(total(execution.execute(context(a)))).isEqualByComparingTo(expected);
            var tx = new PriceLinesTransaction(execution, new CurrencyRounding(RoundingMode.HALF_UP),
                    mock(OutboxEventPublisher.class), mock(AuditTrailService.class),
                    new CurrentActor("service:pricing-service", true), JSON, Clock.systemUTC(), contracts);
            var response = tx.price(new PriceLinesRequest("a".repeat(64), "AC", "USD", 12, JAN, "Q", "NA",
                    JAN, null, List.of(new PriceLinesRequest.Line("A", 120, null, null, null, a.getPool()))));
            assertThat(response.total().amount()).isEqualByComparingTo(expected);
            assertThat(response.lines().getFirst().pool()).isEqualTo(simulated.getLineResults().getFirst().getPool());
        }
    }

    @Test
    void a1_t03_compound8_10_5_deterministicExclusiveWinner_and20PercentCeiling() {
        product("A", "SEAT", "100");
        schedule.tiers(List.of(new VolumeTier("T100", 100, decimal(".08"))))
                .discounts(List.of(new Discount("z", 5, "promo", decimal(".50")),
                        new Discount("a", 5, "promo", decimal(".10")),
                        new Discount("loyalty", 1, null, decimal(".05"))))
                .ceiling(decimal(".20"));
        var result = price(line("1", "A", 120));
        assertThat(total(result)).isEqualByComparingTo("9439.20");
        var line = result.getLineResults().getFirst();
        assertThat(line.getUnitPrice()).isEqualByComparingTo("78.66");
        assertThat(line.getPool().erosion()).isEqualByComparingTo(".2134");
        assertThat(line.getPool().reasons()).contains("DISCOUNT_CEILING");
        assertThat(result.getExplanationCodes()).containsOnlyOnce("DISCOUNT_CEILING");
        assertThat(result.getApprovalTier()).isNull();
        assertThat(result.getApprovalState()).isEqualTo("APPROVED");
    }

    @Test
    void a8_t18_agreementSeparates28PercentErosionFrom10Discretionary() {
        product("A", "SEAT", "100");
        contract("A", "deal", "80");
        schedule.terms(Map.of("id-A", new Terms("deal", Mode.BASE, Set.of("T100"))))
                .discounts(List.of(new Discount("not-permitted", 1, null, decimal(".50"))));
        var line = price(line("1", "A", 100)).getLineResults().getFirst();
        assertThat(line.getUnitPrice()).isEqualByComparingTo("72");
        assertThat(line.getPool().erosion()).isEqualByComparingTo(".28");
        assertThat(line.getPool().discretionary()).isEqualByComparingTo(".10");
    }

    @Test
    void a8_t19_unrounded25PercentFloorOn55Cost_blocks7333_accepts7334_missingCostCannotPass() {
        var a = line("1", "A", 1);
        var b = line("2", "B", 1);
        product("A", "SEAT", "73.33");
        product("B", "SEAT", "200");
        schedule.minimumMargin(decimal(".25"));
        doReturn(Optional.empty()).when(costs).find("A", JAN, JAN);
        var missing = price(a);
        assertThat(missing.getExplanationCodes()).contains("MARGIN_COST_MISSING");
        assertThat(missing.getApprovalTier()).isNull();
        when(costs.find(any(), any(), any())).thenAnswer(call -> Optional.of(new UnitCost(call.getArgument(0),
                "SEAT", decimal("55"), "USD", JAN, 1, Map.of())));
        assertThatThrownBy(() -> price(b, a)).isInstanceOf(BusinessException.class).hasMessageContaining("floor");
        product("A", "SEAT", "73.34");
        assertThat(total(price(a))).isEqualByComparingTo("73.34");
    }

    @Test
    void t25_waterfallNamesTrueThresholdAndExtendsEachAdjustmentByBilledUnits() {
        var result = price(line("z", "A", 60), line("a", "B", 50));
        var first = result.getLineResults().getFirst();
        assertThat(first.getPool().elements().getLast().description()).contains("100");
        var steps = LineWaterfall.steps(0, first, List.of());
        assertThat(steps.get(1).getRuleId()).isEqualTo("T100");
        assertThat(steps.get(1).getAmount()).isEqualByComparingTo("-60");
        assertThat(steps.getLast().getRunningTotal()).isEqualByComparingTo("540");
    }

    @Test
    void t25_recordedInputsRejectChangedCostVersionAndCrossTenantReplay() {
        when(costs.find(any(), any(), any())).thenReturn(
                Optional.of(new UnitCost("A", "SEAT", decimal("5"), "USD", JAN, 1, Map.of())))
                .thenReturn(Optional.of(new UnitCost("A", "SEAT", decimal("6"), "USD", JAN, 2, Map.of())));
        execution.execute(context(line("a", "A", 100)));
        var capture = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(capture.capture());
        var trace = new CalculationTraceCodec(JSON).decode(capture.getValue().getCalculationTrace());
        assertThatThrownBy(() -> execution.replay(trace)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("changed");
        tenant("tenant-b");
        properties.setSchedules(List.of(schedule.tenantId("tenant-b").build()));
        assertThatThrownBy(() -> execution.replay(trace)).isInstanceOf(BusinessException.class);
    }

    @Test
    void a8_priceBookFloorCannotBeUndercutEvenByAPermittedTier() {
        entries.get("A").setFloorPrice(decimal("9.01"));
        assertThatThrownBy(() -> price(line("1", "A", 100))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("floor");
    }

    @Test
    void a8_ambiguousAgreementRequiresReviewAndZeroDenominatorsAreNotApplicable() {
        product("A", "SEAT", "0");
        contract("A", "unmapped", "0");
        var result = price(line("zero", "A", 120));
        var evidence = result.getLineResults().getFirst().getPool();
        assertThat(evidence.reasons()).contains("AGREEMENT_REVIEW", "EROSION_NOT_APPLICABLE",
                "DISCRETIONARY_NOT_APPLICABLE");
        assertThat(evidence.erosion()).isNull();
        assertThat(evidence.discretionary()).isNull();
        assertThat(result.getExplanationCodes()).contains("AGREEMENT_REVIEW");
        assertThat(result.getApprovalState()).isEqualTo("APPROVED");
        assertThat(result.getApprovalTier()).isNull();
    }

    @Test
    void missingCostWithoutMinimumBlocksEvenWhenAnotherReasonWouldRequireReview() {
        doReturn(Optional.empty()).when(costs).find("A", JAN, JAN);
        schedule.ceiling(decimal(".05"));
        assertThatThrownBy(() -> price(line("1", "A", 120))).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getStatus().value()).isEqualTo(422);
            assertThat(ex.getErrorCode()).isEqualTo("POOL_MARGIN_COST_MISSING");
        });
    }

    @Test
    @DisplayName("A8 T19 reports guidance breach on final price for BC-04 to route")
    void a8_t19_configuredGuidanceRoutesFinalPriceToDealDeskWithoutAnAbsoluteBlock() {
        product("A", "SEAT", "100");
        contract("A", "deal", "73.33");
        when(costs.find("A", JAN, JAN)).thenReturn(Optional.of(new UnitCost(
                "A", "SEAT", decimal("55"), "USD", JAN, 1, Map.of())));
        String s = "opencrm.pricing.pooling.schedules[0].";
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(BindPolicy.class, QuantityPoolingConfiguration.class)
                .withBean(PricingProcedureService.class, () -> procedures)
                .withBean(ContractedPriceLookup.class, () -> contracts)
                .withBean(WaterfallExecutor.class, WaterfallExecutor::new)
                .withPropertyValues("opencrm.pricing.pooling.enabled=true", s + "tenant-id=tenant-a",
                        s + "account=AC", s + "region=NA", s + "channel=DIRECT", s + "currency=USD",
                        s + "version=seats-v1", s + "procedure-key=standard", s + "procedure-version=3",
                        s + "unit=SEAT", s + "qualifiers=SUBSCRIPTION", s + "recipients=SUBSCRIPTION",
                        s + "terms[id-A].agreement=deal", s + "terms[id-A].mode=FINAL",
                        s + "tiers[0].tier-id=T100", s + "tiers[0].from-quantity=100",
                        s + "tiers[0].discount-rate=0.1", s + "guidance-margin=0.25",
                        "opencrm.pricing.pooling.quote-client-id=quote-app");
        String basis = "opencrm.pricing.margin.source=cost-basis";
        runner.withBean(CostBasisLookup.class, () -> costs)
                .withPropertyValues(basis, s + "ceiling=0.4", s + "minimum-margin=0.1")
                .run(app -> assertThat(app).hasFailed());
        runner = runner.withBean(CostBasisLookup.class, () -> mock(com.opencrm.pricing.cost.JpaCostBasisLookup.class));
        runner.withPropertyValues(basis, s + "ceiling=0.4").run(app -> assertThat(app).hasFailed());
        runner.withPropertyValues(basis, s + "minimum-margin=0.1").run(app -> assertThat(app).hasFailed());
        runner.withPropertyValues(s + "ceiling=0.4", s + "minimum-margin=0.1").run(app -> assertThat(app).hasFailed());
        runner.withPropertyValues(basis, s + "ceiling=0.4", s + "minimum-margin=0.1").run(app -> {
                    var bound = app.getBean(PoolingProperties.class);
                    assertThat(bound.isEnabled()).isTrue();
                    var request = context(line("first", "A", 120));
                    properties.setSchedules(bound.getSchedules());
                    var result = execution.simulate(request);
                    var evidence = result.getLineResults().getFirst().getPool();
                    assertThat(evidence.scope()).isEqualTo(Scope.LINE);
                    assertThat(evidence.reasons()).contains("FINAL", "MARGIN_GUIDANCE_BREACH");
                    assertThat(result.getExplanationCodes()).contains("MARGIN_GUIDANCE_BREACH");
                    assertThat(result.getApprovalTier()).isNull();
                    assertThat(result.getApprovalState()).isEqualTo("APPROVED");
                    assertThat(total(result)).isEqualByComparingTo("8799.60");
                });
    }

    // ---- DRG-1081 unit-test lane (Unit test bot). "pin" = passes before and after the DRG-1081 fix. ----

    /** Contract A at 80, qty 10 (below the T100 tier). Schedule permits every discount id given. */
    private void b1Scenario(ContractedPriceApplicationMode mode, List<String> contractAllowed, Discount... discounts) {
        execution.setContractedPriceLookup(contracts);
        product("A", "SEAT", "100");
        Set<String> ids = new TreeSet<>();
        for (Discount discount : discounts) ids.add(discount.id());
        schedule.terms(Map.of("id-A", new Terms("deal", mode == ContractedPriceApplicationMode.FINAL ? Mode.FINAL
                        : Mode.BASE, mode == ContractedPriceApplicationMode.FINAL ? Set.of() : ids)))
                .discounts(List.of(discounts));
        when(contracts.find("AC", "A", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "id-A", "AC", "A", "USD", decimal("80"), JAN, null, "deal", null, mode, contractAllowed)));
    }

    private static List<String> adjustmentRuleIds(PricingResult result) {
        return result.getLineResults().getFirst().getPool().elements().stream()
                .filter(element -> element.stage() == ADJUSTMENTS).map(priceElement -> priceElement.ruleId()).toList();
    }

    private CalculationTrace recordedTrace(PricingLineRequest... lines) {
        execution.execute(context(lines));
        var capture = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(capture.capture());
        return new CalculationTraceCodec(JSON).decode(capture.getValue().getCalculationTrace());
    }

    /** Pin: FINAL contract takes no adjustments, whatever the schedule lists. */
    @Test
    void ut_pin_finalContractTakesNoAdjustments_priceUnchanged() {
        b1Scenario(ContractedPriceApplicationMode.FINAL, List.of(),
                new Discount("disc-a", 2, "promo", decimal(".20")), new Discount("disc-b", 1, "promo", decimal(".10")));
        var result = price(line("1", "A", 10));
        assertThat(result.getLineResults().getFirst().getPool().reasons()).contains("FINAL");
        assertThat(adjustmentRuleIds(result)).isEmpty();
        assertThat(total(result)).isEqualByComparingTo("800");
    }

    /** Pin: BASE with an empty allowed set permits nothing (80 x 10). */
    @Test
    void ut_pin_baseWithEmptyAllowedSet_appliesNoAdjustments() {
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of(),
                new Discount("disc-a", 2, "promo", decimal(".20")), new Discount("disc-b", 1, "promo", decimal(".10")));
        var result = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(result)).isEmpty();
        assertThat(total(result)).isEqualByComparingTo("800");
    }

    /** Pin: a blanket ADJUSTMENTS or PERCENT_DISCOUNT allow lets the group's top-priority winner apply: 80 x 0.80 x 10. */
    @Test
    void ut_pin_blanketAllow_winnerOfTheGroupApplies() {
        for (String blanket : List.of("ADJUSTMENTS", "PERCENT_DISCOUNT")) {
            b1Scenario(ContractedPriceApplicationMode.BASE, List.of(blanket),
                    new Discount("disc-a", 2, "promo", decimal(".20")), new Discount("disc-b", 1, "promo", decimal(".10")));
            var result = price(line("1", "A", 10));
            assertThat(adjustmentRuleIds(result)).as(blanket).containsExactly("disc-a");
            assertThat(total(result)).as(blanket).isEqualByComparingTo("640");
        }
    }

    /** Allowed ids are trimmed and upper-cased; the sibling " pct-10 " must be allowed for discount id "PCT-10". */
    @Test
    void ut_paddedMixedCaseAllowedId_matchesDiscountAndSurvivesCollapse() {
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of(" pct-10 "),
                new Discount("disc-a", 2, "promo", decimal(".20")), new Discount("PCT-10", 1, "promo", decimal(".10")));
        var result = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(result)).containsExactly("PCT-10");
        assertThat(total(result)).isEqualByComparingTo("720");
    }

    /** Pin of current behavior: only the allowed list is trimmed, so a discount id with padding never matches. */
    @Test
    void ut_pin_discountIdWithWhitespaceIsNotMatchedByTrimmedAllowedId() {
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of(" pct-10 "),
                new Discount("disc-a", 2, "promo", decimal(".20")), new Discount(" PCT-10", 1, "promo", decimal(".10")));
        var result = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(result)).isEmpty();
        assertThat(total(result)).isEqualByComparingTo("800");
    }

    /** B1 through the audit trace: the recorded BASE mode and allowed list replay to the same sibling price and hash. */
    @Test
    void ut_b1Replay_recordedModeAndAllowedList_applySiblingWithMatchingHash() {
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of("disc-b"),
                new Discount("disc-a", 2, "promo", decimal(".20")), new Discount("disc-b", 1, "promo", decimal(".10")));
        var live = execution.execute(context(line("1", "A", 10)));
        var capture = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(capture.capture());
        var trace = new CalculationTraceCodec(JSON).decode(capture.getValue().getCalculationTrace());
        assertThat(trace.contractedPrices().get("A").applicationMode()).isEqualTo(ContractedPriceApplicationMode.BASE);
        assertThat(trace.contractedPrices().get("A").allowedAdjustments()).containsExactly("disc-b");
        clearInvocations(contracts);
        var replay = execution.replay(trace).result();
        verifyNoInteractions(contracts);
        assertThat(adjustmentRuleIds(replay)).containsExactly("disc-b");
        assertThat(total(replay)).isEqualByComparingTo("720");
        assertThat(total(live)).isEqualByComparingTo("720");
        assertThat(replay.getLineResults().getFirst().getPool().inputHash())
                .isEqualTo(live.getLineResults().getFirst().getPool().inputHash());
    }

    /** Live side: the replayed first line has no pool evidence. The real resolve runs; only apply() drops it. */
    @Test
    void ut_replayGuard_missingFirstLineEvidenceOnLiveSide_isPoolReplayMismatch() {
        var trace = recordedTrace(line("1", "A", 60), line("2", "B", 50));
        var pooling = spy(new QuantityPooling(properties, procedures, contracts, costs, new WaterfallExecutor()));
        doAnswer(call -> {
            PoolPlan plan = (PoolPlan) call.callRealMethod();
            PoolPlan dropping = spy(plan);
            doAnswer(applied -> {
                applied.callRealMethod();
                List<PricingLineResult> lines = applied.getArgument(0);
                lines.getFirst().setPool(null);
                return null;
            }).when(dropping).apply(any());
            return dropping;
        }).when(pooling).resolve(any(), any(), any(), any(), any(), any(), any());
        execution.setQuantityPooling(pooling);
        assertThatThrownBy(() -> execution.replay(trace)).isNotInstanceOf(NullPointerException.class)
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    /** Pin: the recorded first line has no evidence. */
    @Test
    void ut_pin_replayGuard_missingFirstLineEvidenceOnRecordedSide_isPoolReplayMismatch() {
        var trace = recordedTrace(line("1", "A", 60), line("2", "B", 50));
        trace.result().getLineResults().getFirst().setPool(null);
        assertThatThrownBy(() -> execution.replay(trace)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    /** Recorded evidence carrying the same lineId twice cannot be a faithful record. */
    @Test
    void ut_replayGuard_duplicateRecordedLineId_isPoolReplayMismatch() {
        var trace = recordedTrace(line("1", "A", 60), line("2", "B", 50));
        var lines = trace.result().getLineResults();
        lines.getLast().setPool(lines.getFirst().getPool());
        assertThatThrownBy(() -> execution.replay(trace)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    /** Hash drift on the middle of three lines (neither first nor last) must be caught. */
    @Test
    void ut_replayGuard_driftOnNonLastNonFirstLine_isPoolReplayMismatch() {
        var trace = recordedTrace(line("1", "A", 40), line("2", "B", 30), line("3", "A", 30));
        var drifted = price(line("1", "A", 40), line("2", "B", 31), line("3", "A", 30));
        trace.result().getLineResults().get(1).setPool(drifted.getLineResults().get(1).getPool());
        assertThatThrownBy(() -> execution.replay(trace)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
    }

    @Test
    void drg1098_blankEntriesCaseSensitiveAgreementIntersectionAndLexicalTieBreakUnderBase() {
        // Blank-only BASE allow-list permits no discounts.
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of("   ", "\t"),
                new Discount("disc-a", 2, "promo", decimal(".20")));
        var blankResult = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(blankResult)).isEmpty();
        assertThat(total(blankResult)).isEqualByComparingTo("800");

        // Agreement allowed IDs stay strictly case-sensitive even when BASE contract allows case-insensitively.
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of("disc-a"),
                new Discount("DISC-A", 2, "promo", decimal(".20")));
        schedule.terms(Map.of("id-A", new Terms("deal", Mode.BASE, Set.of("disc-a"))));
        var caseMismatch = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(caseMismatch)).isEmpty();
        assertThat(total(caseMismatch)).isEqualByComparingTo("800");

        schedule.terms(Map.of("id-A", new Terms("deal", Mode.BASE, Set.of("DISC-A"))));
        var caseMatch = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(caseMatch)).containsExactly("DISC-A");
        assertThat(total(caseMatch)).isEqualByComparingTo("640");

        // Equal-priority pooled discounts break ties by lexical ID (not best price): "a" (10%) beats "z" (50%).
        b1Scenario(ContractedPriceApplicationMode.BASE, List.of("ADJUSTMENTS"),
                new Discount("z", 5, "promo", decimal(".50")),
                new Discount("a", 5, "promo", decimal(".10")));
        var tieResult = price(line("1", "A", 10));
        assertThat(adjustmentRuleIds(tieResult)).containsExactly("a");
        assertThat(total(tieResult)).isEqualByComparingTo("720");
    }

    @Test
    void drg1086_invalidNestedPooledQuoteOverHttpMatchesMalformedAndOrdinaryMiss404() throws Exception {
        properties.setSchedules(List.of(schedule.build()));
        PricingExecutionService pricingSpy = spy(execution);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PoolExecutionController(pricingSpy, properties))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        var wireJson = new tools.jackson.databind.ObjectMapper();

        // Parseable invalid nested PooledQuote.Line payloads (bad lineId and quantity > 1_000_000).
        PooledQuote badLineId = new PooledQuote("tenant-a", "Q", "AC", "NA", "USD", JAN, 12, "seats-v1", null, "NEW",
                List.of(new PooledQuote.Line("bad\nline", "A", 120, "SEAT", null, "b", "g", JAN, MAR)));
        PooledQuote overMaxQty = new PooledQuote("tenant-a", "Q", "AC", "NA", "USD", JAN, 12, "seats-v1", null, "NEW",
                List.of(new PooledQuote.Line("1", "A", PooledQuote.MAX_QUANTITY + 1, "SEAT", null, "b", "g", JAN, MAR)));
        PooledQuote wrongTenantMiss = snapshot("tenant-b", "SEAT");

        String controlledTraceId = "trace-pool-404-controlled";
        MDC.put("traceId", controlledTraceId);
        try {
            for (String payload : List.of(
                    wireJson.writeValueAsString(badLineId),
                    wireJson.writeValueAsString(overMaxQty),
                    "{malformed-json",
                    wireJson.writeValueAsString(wrongTenantMiss))) {
                String content = mvc.perform(post("/internal/v1/pricing/pooled-quotes")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                        .andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                        .andExpect(jsonPath("$.message").value("Quote not found"))
                        .andExpect(jsonPath("$.traceId").value(controlledTraceId))
                        .andExpect(jsonPath("$.data").doesNotExist())
                        .andExpect(jsonPath("$.errors").doesNotExist())
                        .andExpect(jsonPath("$.pagination").doesNotExist())
                        .andReturn().getResponse().getContentAsString();
                JsonNode body = JSON.readTree(content);
                assertThat(body.fieldNames()).toIterable()
                        .containsOnly("success", "message", "errorCode", "traceId", "timestamp");
                assertThat(body.path("message").asText())
                        .doesNotContain("bad\nline").doesNotContain("lineId").doesNotContain("quantity");
            }
        } finally {
            MDC.remove("traceId");
        }
        verify(pricingSpy, never()).execute(any());
        verifyNoInteractions(audits);

        // Valid request still succeeds with 200 OK; unauthorized caller still receives 403 POOL_FORBIDDEN.
        mvc.perform(post("/internal/v1/pricing/pooled-quotes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wireJson.writeValueAsString(snapshot("tenant-a", "SEAT"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.waterfall.netPrice").value(1080));

        Jwt deskJwt = Jwt.withTokenValue("fixture").header("alg", "none").subject("desk").claim("tid", "tenant-a").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(deskJwt, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_DEAL_DESK"))));
        mvc.perform(post("/internal/v1/pricing/pooled-quotes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wireJson.writeValueAsString(snapshot("tenant-a", "SEAT"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("POOL_FORBIDDEN"))
                .andExpect(jsonPath("$.data").doesNotExist());
        validator.destroy();
    }

    @Test
    void drg1086_pricingLineRequestValidatesNestedPoolLineDirectly() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();

            PricingLineRequest invalidNewline = PricingLineRequest.builder()
                    .productExternalId("A").quantity(10)
                    .pool(new PoolLine("bad\nline", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, MAR))
                    .build();
            assertThat(validator.validate(invalidNewline))
                    .extracting(v -> v.getPropertyPath().toString())
                    .contains("pool.lineId");

            PricingLineRequest tooLongLineId = PricingLineRequest.builder()
                    .productExternalId("A").quantity(10)
                    .pool(new PoolLine("x".repeat(129), "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, MAR))
                    .build();
            assertThat(validator.validate(tooLongLineId))
                    .extracting(v -> v.getPropertyPath().toString())
                    .contains("pool.lineId");

            PricingLineRequest validBoundary = PricingLineRequest.builder()
                    .productExternalId("A").quantity(10)
                    .pool(new PoolLine("x".repeat(128), "seats-v1", "DIRECT", "b", "g".repeat(100), "u".repeat(50), JAN, MAR))
                    .build();
            assertThat(validator.validate(validBoundary)).isEmpty();

            PricingLineRequest absentPool = PricingLineRequest.builder()
                    .productExternalId("A").quantity(10)
                    .pool(null)
                    .build();
            assertThat(validator.validate(absentPool)).isEmpty();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(com.opencrm.pricing.execution.margin.MarginProperties.class)
    static class BindPolicy {}

    private static void tenant(String id) {
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "none").subject("app").claim("azp", "quote-app").claim("tid", id).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_INTERNAL_INVOKE"))));
    }

    private void product(String sku, String unit, String list) {
        entries.put(sku, ProductEntryResolveDto.builder().entryMatched(true).currency("USD")
                .listPrice(decimal(list)).build());
        products.put(sku, PricingProduct.builder().externalId(sku).category(ProductCategory.SUBSCRIPTION)
                .unitOfMeasure(unit).build());
    }

    private void contract(String sku, String agreement, String price) {
        when(contracts.find("AC", sku, "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "id-" + sku, "AC", sku, "USD", decimal(price), JAN, null, agreement, null)));
    }

    private static PricingLineRequest line(String id, String sku, int count) {
        return PricingLineRequest.builder().productExternalId(sku).quantity(count)
                .pool(new PoolLine(id, "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, MAR)).build();
    }

    private PricingContext context(PricingLineRequest... lines) {
        properties.setSchedules(List.of(schedule.build()));
        return PricingContext.builder().customerExternalId("AC").region("NA").currency("USD").quoteExternalId("Q")
                .durationInMonths(12).pricingDate(JAN).termStartDate(JAN).lineItems(List.of(lines)).build();
    }

    private PricingResult price(PricingLineRequest... lines) {
        return execution.simulate(context(lines));
    }

    private static BigDecimal total(PricingResult result) {
        return result.getWaterfall().getNetPrice();
    }

    private static BigDecimal decimal(String number) {
        return new BigDecimal(number);
    }
}
