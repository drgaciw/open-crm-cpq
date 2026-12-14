package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.lines.LineWaterfall;
import com.opencrm.pricing.managed.Decision;
import com.opencrm.pricing.managed.PolicyCompiler;
import com.opencrm.pricing.managed.PolicyDefinition;
import com.opencrm.pricing.managed.PolicyRegistry;
import com.opencrm.pricing.managed.PolicyRevision;
import com.opencrm.pricing.managed.Tier;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class ManagedPricingExecutionTest {
    private static final LocalDate DATE = LocalDate.of(2026, 6, 1);
    private final PolicyRegistry registry = mock(PolicyRegistry.class);
    private final PolicyCompiler compiler = new PolicyCompiler(new CurrencyRounding(RoundingMode.HALF_UP));
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
    private final RuleRepository rules = mock(RuleRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final RuleSetRepository sets = mock(RuleSetRepository.class);
    private final PricingExecutionService service = new PricingExecutionService(customers,
            mock(PricingProductRepository.class), sets, rules, books, audits, new PricingContextValidator(),
            new MetricsCalculator(), new ObjectMapper().findAndRegisterModules(),
            new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));

    @BeforeEach
    void setUp() throws Exception {
        service.setClock(Clock.fixed(DATE.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        when(customers.findByExternalIdAndDeletedFalse("customer")).thenReturn(Optional.of(Customer.builder()
                .externalId("customer").segment(CustomerSegment.SMB).build()));
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .entries(Map.of("SEAT", ProductEntryResolveDto.builder().entryMatched(true)
                        .listPrice(new BigDecimal("100.00")).build())).build());
        when(sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("Legacy").build()));
        try (var stream = getClass().getResourceAsStream("/rules/volume-discount-named-seat.drl")) {
            var legacy = Rule.builder().id(1L).name("Volume").priority(100).explanationCode("LEGACY")
                    .content(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).build();
            when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                    .thenReturn(List.of(legacy));
        }
    }

    private static PricingContext context() {
        var line = PricingLineRequest.builder().lineItemType("SAAS_SEAT_NAMED").quantity(500)
                .productExternalId("SEAT").metadata(Map.of("policyVersion", 999, "policySkipReason", "FORGED",
                        "policyRule", "spoof", "policyId", 123, "unrelated", "keep")).build();
        return PricingContext.builder().quoteExternalId("quote").customerExternalId("customer")
                .currency("USD").durationInMonths(12).region("NA").subscriptionType("NEW")
                .metadata(Map.of("segment", "ENTERPRISE")).lineItems(List.of(line)).build();
    }

    private PolicyRevision revision(int version, int percent) {
        var policy = new PolicyDefinition("SEAT_POLICY", "Seats", DATE, DATE.plusYears(1),
                "NA", "SMB", "NEW", List.of(new Decision("VOLUME", "Volume", 10, "DISC_VOLUME_NAMED_SEAT",
                        "SAAS_SEAT_NAMED", 12, List.of(new Tier(500, "PERCENT_OFF", BigDecimal.valueOf(percent))),
                        null, null, "EXCLUSIVE", null)));
        return new PolicyRevision(42L, version, "DRAFT", policy, compiler.digest(policy), "author", null, List.of());
    }

    @Test
    void ordinaryPricingNeverAcceptsCallerAuthoredPolicyEvidence() {
        var result = service.simulate(context());
        var line = result.getLineResults().getFirst();
        assertThat(line.getFinalPrice()).isEqualByComparingTo("50000");
        assertThat(result.getWaterfall().getListPrice()).isEqualByComparingTo("100");
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("50000");
        assertThat(line.getMetadata()).containsEntry("unrelated", "keep")
                .doesNotContainKeys("policyVersion", "policyRule", "policySkipReason", "policyId");
        verifyNoInteractions(audits, registry);
    }

    @Test
    void managedLiveReplacesSeededDiscountOnceForEntireCalculation() {
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        when(registry.resolve(DATE, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision(3, 12)));
        var context = context();
        context.setMetadata(Map.of("dealType", "NEW", "segment", "ENTERPRISE"));
        context.setSubscriptionType("SAAS");
        context.setLineItems(List.of(context.getLineItems().getFirst(), context().getLineItems().getFirst()));
        var result = service.execute(context);
        assertThat(result.getLineResults()).allSatisfy(line -> {
            assertThat(line.getFinalPrice()).isEqualByComparingTo("44000");
            assertThat(line.getUnitPrice()).isEqualByComparingTo("88");
            assertThat(line.getDiscountAmount()).isEqualByComparingTo("6000");
            assertThat(line.getExplanationCodes()).containsExactly("DISC_VOLUME_NAMED_SEAT");
            assertThat(line.getMetadata()).containsEntry("policyVersion", 3).containsEntry("policyTier", "500")
                    .containsEntry("policyBefore", new BigDecimal("50000.00")).doesNotContainKey("policyId");
        });
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("88000");
        assertThat(result.getWaterfall().getListPrice()).isEqualByComparingTo("100000");
        assertThat(result.getWaterfall().getSteps()).filteredOn(s -> s.getStepType() == WaterfallStepType.DISCOUNT)
                .hasSize(2).allSatisfy(s -> {
                    assertThat(s.getRevision()).isEqualTo("3");
                    assertThat(s.getReason()).isEqualTo("DISC_VOLUME_NAMED_SEAT");
                });
        verify(registry).resolve(DATE, "NA", "SMB", "NEW");
        verify(audits).save(argThat(a -> a.getOutputSnapshot().contains("DISC_VOLUME_NAMED_SEAT")));
    }

    @Test
    void keepsLegacyOutsideScopeAndHonorsContractEvenWhenItsPriceEqualsList() {
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        var legacy = service.simulate(context()).getLineResults().getFirst();
        assertThat(legacy.getFinalPrice()).isEqualByComparingTo("44000");
        assertThat(legacy.getExplanationCodes()).containsExactly("LEGACY");
        when(registry.resolve(DATE, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision(3, 12)));
        var price = ContractedUnitPrice.ofFinal(new BigDecimal("100"), "agreement");
        var contracted = service.simulate(context(), null, Map.of("SEAT", price)).getLineResults().getFirst();
        assertThat(contracted.getFinalPrice()).isEqualByComparingTo("50000");
        assertThat(contracted.getMetadata()).containsEntry("policySkipReason", "CONTRACT");
        verifyNoInteractions(audits);
    }

    @Test
    void pinnedPreviewUsesZeroPercentPublicationAndDoesNotCompoundWithLegacy() {
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        when(registry.resolve(DATE, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision(1, 0)));
        var pair = service.comparePolicy(context(), revision(2, 12));
        assertThat(pair.baseline().getWaterfall().getNetPrice()).isEqualByComparingTo("50000");
        assertThat(pair.candidate().getWaterfall().getNetPrice()).isEqualByComparingTo("44000");
        assertThat(pair.matched()).isTrue();
        verify(books).resolveBatch(any(), any());
        verify(customers).findByExternalIdAndDeletedFalse("customer");
        verify(registry).resolve(DATE, "NA", "SMB", "NEW");
        verifyNoInteractions(audits);
    }

    private final tools.jackson.databind.ObjectMapper json = new tools.jackson.databind.ObjectMapper();

    private ManagedComparisonController controller() {
        service.setManagedPolicy(registry, compiler);
        var revision = revision(2, 12);
        when(registry.candidate(42L, revision.digest())).thenReturn(revision);
        when(registry.beginComparison(42L, revision.digest())).thenReturn("token");
        return new ManagedComparisonController(service, registry, json);
    }

    private tools.jackson.databind.JsonNode request(Object... contexts) {
        return json.valueToTree(Map.of("digest", revision(2, 12).digest(), "contexts", contexts));
    }

    @Test
    void previewWorksWhileDisabledAndSeparatesCurrenciesWithoutAnAudit() {
        var euro = context();
        euro.setCurrency("EUR");
        euro.getLineItems().getFirst().setListPriceOverride(new BigDecimal("100.00"));
        var response = controller().compare(42L, request(context(), euro, context())).getData();
        assertThat(response.liveEnabled()).isFalse();
        assertThat(response.results()).hasSize(3).allSatisfy(row -> {
            assertThat(row.error()).isNull();
            assertThat(row.baseline().getWaterfall().getNetPrice()).isEqualByComparingTo("50000");
            assertThat(row.candidate().getWaterfall().getNetPrice()).isEqualByComparingTo("44000");
            assertThat(row.delta()).isEqualByComparingTo("-6000");
        });
        assertThat(response.totals().get("USD")).isEqualByComparingTo("-12000");
        assertThat(response.totals().get("EUR")).isEqualByComparingTo("-6000");
        var sequence = inOrder(registry, books);
        sequence.verify(registry).beginComparison(42L, revision(2, 12).digest());
        sequence.verify(books, times(3)).resolveBatch(any(), any());
        sequence.verify(registry).recordComparison(42L, revision(2, 12).digest(), "token");
        verify(registry, never()).resolve(any(), any(), any(), any());
        verifyNoInteractions(audits);
    }

    @Test
    void badRowsAreIsolatedAndNeverCertifyTheBatch() {
        var missing = context();
        missing.setCustomerExternalId("missing");
        var outOfWindow = context();
        outOfWindow.setPricingDate(DATE.plusYears(1));
        service.setLineRulesEnabled(true);
        var response = controller().compare(42L, request(missing, null, outOfWindow, context())).getData();
        assertThat(response.results()).hasSize(4);
        assertThat(response.results().get(0).error()).isNotBlank();
        assertThat(response.results().get(1).error()).isNotBlank();
        assertThat(response.results().get(2).delta()).isEqualByComparingTo("0");
        assertThat(response.results().get(2).candidate().getWaterfall().getNetPrice()).isEqualByComparingTo("44000");
        assertThat(response.results().get(3).candidate().getLineResults().getFirst().getMetadata())
                .containsEntry("policyVersion", 2);
        verify(registry, never()).recordComparison(anyLong(), any(), any());
        verifyNoInteractions(audits);
    }

    @Test
    void allSkippedOrForgedRequestsCannotCertifyARevision() {
        var controller = controller();
        var shortTerm = context();
        shortTerm.setDurationInMonths(11);
        assertThatThrownBy(() -> controller.compare(42L, request(shortTerm)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("matched");
        assertThatThrownBy(() -> controller.compare(42L, json.readTree("""
                {"tenantId":"another","digest":"forged","contexts":[{}]}
                """))).isInstanceOf(BusinessException.class);
        verify(registry, never()).recordComparison(anyLong(), any(), any());
        verifyNoInteractions(audits);
    }

    @Test
    void httpComparisonReturnsTheEnvelopeAndAnExtendedAmountDelta() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller())
                .setMessageConverters(new JacksonJsonHttpMessageConverter()).build();
        mvc.perform(post("/api/v1/rule-sets/managed/42/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request(context()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.results[0].candidate.lineResults[0].metadata.policyTier").value("500"))
                .andExpect(jsonPath("$.data.results[0].baseline.lineResults[0].finalPrice").value(50000.0))
                .andExpect(jsonPath("$.data.results[0].candidate.lineResults[0].finalPrice").value(44000.0))
                .andExpect(jsonPath("$.data.totals.USD").value(-6000.0));
        verifyNoInteractions(audits);
    }

    @Test
    void alreadyAdjustedLinesRetainTheirMainPassPrice() {
        var rule = Rule.builder().id(8L).priority(100).name("Adjusted").content("""
                package test;
                import com.opencrm.pricing.waterfall.PricingLineResult;
                rule "Adjusted"
                when
                    $line : PricingLineResult()
                then
                    $line.setFinalPrice(new java.math.BigDecimal("40000.00"));
                end
                """).build();
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(rule));
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        when(registry.resolve(DATE, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision(3, 12)));
        var line = service.simulate(context()).getLineResults().getFirst();
        assertThat(line.getFinalPrice()).isEqualByComparingTo("40000");
        assertThat(line.getMetadata()).containsEntry("policySkipReason", "ALREADY_ADJUSTED");
        verifyNoInteractions(audits);
    }

    @Test
    void emptyLinesCannotCertifyAndAbsentMetadataDoesNotPreventAValidComparison() {
        var empty = context();
        empty.setLineItems(List.of());
        var valid = context();
        valid.setMetadata(null);
        valid.getLineItems().getFirst().setMetadata(null);
        var result = controller().compare(42L, request(empty, valid)).getData();
        assertThat(result.results().getFirst().error()).contains("INVALID_CONTEXT");
        assertThat(result.results().getLast().delta()).isEqualByComparingTo("-6000");
        verify(registry, never()).recordComparison(anyLong(), any(), any());
        verifyNoInteractions(audits);
    }

    @Test
    void deniedRevisionStopsBeforeAnyPriceLookupOrComparisonRecord() {
        var endpoint = controller();
        var denied = new BusinessException("Revision is not visible", PolicyRegistry.NOT_FOUND);
        when(registry.candidate(eq(77L), anyString())).thenThrow(denied);
        assertThatThrownBy(() -> endpoint.compare(77L, request(context()))).isSameAs(denied);
        verify(registry, never()).beginComparison(anyLong(), any());
        verify(registry, never()).recordComparison(anyLong(), any(), any());
        verifyNoInteractions(customers, books, audits);
    }

    @Test
    void managedFlatStepsNeverReduceTheNextScheduledLinesRunningTotal() {
        var flat = PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE)
                .lineIndex(0).revision("3").runningTotal(new BigDecimal("44000")).build();
        var period = PricingWaterfallStep.builder().stepType(WaterfallStepType.PERIOD_SELECTION)
                .lineIndex(1).runningTotal(new BigDecimal("250")).build();
        var scheduled = PricingLineResult.builder().pricedPeriods(List.of()).build();
        var steps = LineWaterfall.steps(1, scheduled, List.of(flat, period));
        assertThat(steps.getFirst().getRunningTotal()).isEqualByComparingTo("250");
    }

    @Test
    void globalDraftDoesNotDisplaceAnExistingRegionalWinner() {
        service.setManagedPolicy(registry, compiler);
        service.setLineRulesEnabled(true);
        var regional = revision(3, 12);
        var global = new PolicyDefinition("GLOBAL", "Global", DATE, null, null, null, null,
                revision(4, 20).definition().rules());
        var draft = new PolicyRevision(89L, 4, "DRAFT", global, compiler.digest(global), "author", null, List.of());
        when(registry.resolve(DATE, "NA", "SMB", "NEW")).thenReturn(Optional.of(regional));
        when(registry.wouldBeShadowed(draft, regional)).thenReturn(true);
        var pair = service.comparePolicy(context(), draft);
        assertThat(pair.candidate().getWaterfall().getNetPrice()).isEqualByComparingTo("44000");
        assertThat(pair.matched()).isFalse();
        verify(registry).resolve(DATE, "NA", "SMB", "NEW");
        verifyNoInteractions(audits);
    }
}
