package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.DiscountBreakdown;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.MultiPeriodGovernanceResult;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.MARGIN_GUIDANCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1030 (A1 + A8, T01..T03, T18..T19): Unified execute/simulate/simulateBulk, exclusivity groups, and per-period breaches")
class UnifiedPricingAndStackingGovernanceTest {

    private static final LocalDate PRICING_DATE = LocalDate.of(2026, 12, 12);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    /** 8% volume tier rule for qty >= 100 applied to current unit price. */
    private static final String EIGHT_PCT_TIER_DRL = """
            package tier;
            import com.opencrm.pricing.waterfall.PricingLineResult;
            import java.math.BigDecimal;
            import java.math.RoundingMode;
            rule "Tier 8 percent for qty >= 100"
            no-loop true
            when
                $line : PricingLineResult(quantity >= 100)
            then
                BigDecimal discounted = $line.getUnitPrice().multiply(new BigDecimal("0.92")).setScale(6, RoundingMode.HALF_UP);
                $line.setUnitPrice(discounted);
                $line.setFinalPrice(discounted.multiply(BigDecimal.valueOf($line.getQuantity())));
            end
            """;

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    @DisplayName("T01/T02 Unified Price Sources: execute(), simulate(), and simulateBulk() resolve identical FINAL ($9,600) and BASE ($8,832) totals; simulate writes ZERO audit logs")
    void unifiedExecuteSimulateAndBulkProduceIdenticalFinalAndBaseTotalsWithoutAuditInSimulate() {
        ContractedPriceLookup lookup = mock(ContractedPriceLookup.class);
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService service = buildService(EIGHT_PCT_TIER_DRL, auditRepo, lookup);

        // 1. FINAL contracted price ($80, qty=120, list=$100, 8% tier rule active) -> $9,600 across ALL 3 paths
        when(lookup.find("CUST-1", "SKU-1", "USD", PRICING_DATE)).thenReturn(Optional.of(new ContractedPriceDto(
                "cp-final", "CUST-1", "SKU-1", "USD", d("80.000000"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-1", CLOCK.instant(),
                ContractedPriceApplicationMode.FINAL, List.of())));

        PricingContext ctx = context();
        PricingResult simulated = service.simulate(ctx);
        BulkPricingSimulationResponse bulk = service.simulateBulk(List.of(context()));
        verify(auditRepo, never()).save(any());

        PricingResult executed = service.execute(context());
        verify(auditRepo, times(1)).save(any());

        assertThat(executed.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("9600.00");
        assertThat(simulated.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("9600.00");
        assertThat(bulk.getResults().getFirst().getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("9600.00");

        // 2. Explicit BASE contracted price allowing TIER_VOLUME / tier rule -> $8,832 across ALL 3 paths
        when(lookup.find("CUST-1", "SKU-1", "USD", PRICING_DATE)).thenReturn(Optional.of(new ContractedPriceDto(
                "cp-base", "CUST-1", "SKU-1", "USD", d("80.000000"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-2", CLOCK.instant(),
                ContractedPriceApplicationMode.BASE, List.of("TIER_VOLUME", "Tier 8 percent for qty >= 100"))));

        PricingResult simBase = service.simulate(context());
        BulkPricingSimulationResponse bulkBase = service.simulateBulk(List.of(context()));
        PricingResult execBase = service.execute(context());

        assertThat(execBase.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("8832.00");
        assertThat(simBase.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("8832.00");
        assertThat(bulkBase.getResults().getFirst().getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("8832.00");
        // Still only 2 audit saves total (execute calls only; zero from simulate or simulateBulk)
        verify(auditRepo, times(2)).save(any());
    }

    @Test
    @DisplayName("T18 Exclusivity Group: one winner per exclusivityGroup (best commercial price, tie broken by lexical ruleId) while non-exclusive discounts compound")
    void t18ExclusivityGroupSelectsBestPriceAndBreaksTiesLexically() {
        WaterfallExecutor executor = new WaterfallExecutor();
        ProcedureDefinition proc = new ProcedureDefinition("std", 1, List.of(LIST_PRICE, ADJUSTMENTS));

        // Group "promo": promo-b gives 15% ($85), promo-a gives 10% ($90) -> promo-b wins ($85)
        // Non-exclusive "loyalty" (prio 5) compounds 10% on $85 -> $76.50
        LineInputs bestWins = new LineInputs("SKU-1", 1, d("100.00"), null, List.of(),
                List.of(
                        new Adjustment("promo-a", "Promo 10%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.10"), 20, "promo"),
                        new Adjustment("promo-b", "Promo 15%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.15"), 15, "promo"),
                        new Adjustment("loyalty", "Loyalty 10%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.10"), 5, null)),
                null, null);

        WaterfallExecution res = executor.execute(proc, bestWins);
        assertThat(res.netUnitPrice()).isEqualTo(d("76.500000"));
        assertThat(res.elements()).extracting(PriceElement::ruleId).containsExactly(null, "promo-b", "loyalty");

        // Tie on commercial price ($85 vs $85): lexical ruleId "promo-a" wins over "promo-z"
        LineInputs tied = new LineInputs("SKU-1", 1, d("100.00"), null, List.of(),
                List.of(
                        new Adjustment("promo-z", "Promo Z 15%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.15"), 20, "promo"),
                        new Adjustment("promo-a", "Promo A $15", Adjustment.Kind.AMOUNT_DISCOUNT, d("15.00"), 10, "promo")),
                null, null);
        WaterfallExecution tieRes = executor.execute(proc, tied);
        assertThat(tieRes.netUnitPrice()).isEqualTo(d("85.000000"));
        assertThat(tieRes.elements()).extracting(PriceElement::ruleId).containsExactly(null, "promo-a");
    }

    @Test
    @DisplayName("T19 Erosion vs Discretionary Discount, positive denominator guard, exact $55/25% floor ($73.34 passes, $73.33 fails), and independent per-period breach isolation")
    void t19ErosionDiscretionaryExactFloorAndIndependentPerPeriodBreaches() {
        CommercialDiscountAndFloorEvaluator evaluator = new CommercialDiscountAndFloorEvaluator();

        // $100 list -> $80 agreement -> $72 net = 28% total erosion & 10% discretionary discount
        DiscountBreakdown breakdown = evaluator.computeDiscountBreakdown(d("100.00"), d("80.00"), d("72.00"));
        assertThat(breakdown.totalReductionApplicable()).isTrue();
        assertThat(breakdown.totalReductionFromListPct()).isEqualTo(d("0.2800"));
        assertThat(breakdown.discretionaryApplicable()).isTrue();
        assertThat(breakdown.discretionaryDiscountPct()).isEqualTo(d("0.1000"));

        // Non-positive denominator guard -> explicit non-applicable result (no ArithmeticException)
        DiscountBreakdown zeroBase = evaluator.computeDiscountBreakdown(BigDecimal.ZERO, d("-10.00"), d("0.00"));
        assertThat(zeroBase.totalReductionApplicable()).isFalse();
        assertThat(zeroBase.totalReductionFromListPct()).isNull();
        assertThat(zeroBase.discretionaryApplicable()).isFalse();
        assertThat(zeroBase.discretionaryDiscountPct()).isNull();

        // Exact floor check: $55 cost at 25% floor requires >= $73.34; $73.33 MUST fail!
        Guidance band = new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2");
        WaterfallExecutor executor = new WaterfallExecutor();
        ProcedureDefinition proc = new ProcedureDefinition("std", 1, List.of(LIST_PRICE, MARGIN_GUIDANCE));

        WaterfallExecution failAt7333 = executor.execute(proc,
                new LineInputs("SKU-1", 1, d("73.33"), null, List.of(), List.of(), d("55.00"), band));
        WaterfallExecution passAt7334 = executor.execute(proc,
                new LineInputs("SKU-1", 1, d("73.34"), null, List.of(), List.of(), d("55.00"), band));
        assertThat(failAt7333.margin().position()).isEqualTo(com.opencrm.pricing.procedure.MarginFacts.BandPosition.BELOW_FLOOR);
        assertThat(passAt7334.margin().position()).isEqualTo(com.opencrm.pricing.procedure.MarginFacts.BandPosition.BELOW_TARGET);

        // Independent per-period breach isolation: high-margin Period 2 ($120) NEVER hides failing Period 1 ($73.33)
        MultiPeriodGovernanceResult multi = evaluator.evaluatePeriods(List.of(
                new PeriodEvaluationInput("P1", d("100.00"), d("80.00"), d("73.33"), d("55.00"), band, d("70.00"), d("150.00"), 10),
                new PeriodEvaluationInput("P2", d("100.00"), d("100.00"), d("120.00"), d("55.00"), band, d("70.00"), d("150.00"), 10),
                new PeriodEvaluationInput("P3", d("100.00"), d("80.00"), d("73.34"), d("55.00"), band, d("70.00"), d("150.00"), 10)));
        assertThat(multi.anyBreach()).isTrue();
        assertThat(multi.breachedPeriodIds()).containsExactly("P1", "P2"); // P1 BELOW_FLOOR, P2 ABOVE_CEILING (margin 54.17% > 50%); P3 passes!
        assertThat(multi.periodOutcomes().get(0).guidanceFloorBreached()).isTrue();
        assertThat(multi.periodOutcomes().get(1).guidanceCeilingBreached()).isTrue();
        assertThat(multi.periodOutcomes().get(2).anyBreach()).isFalse();
    }

    private PricingExecutionService buildService(
            String drl, PricingAuditLogRepository auditRepo, ContractedPriceLookup lookup) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("CUST-1"))
                .thenReturn(Optional.of(Customer.builder().externalId("CUST-1").name("Acme").build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        RuleRepository rules = mock(RuleRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("tier-rules").build()));
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("Tier 8 percent for qty >= 100")
                        .priority(10).content(drl).build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD")
                .entries(Map.of("SKU-1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(d("100.00")).currency("USD").build()))
                .build());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("SKU-1").currency("USD").productType(ProductType.SAAS_SEAT_NAMED).build()));

        PricingExecutionService service = new PricingExecutionService(
                customers, products, ruleSets, rules, books, auditRepo,
                new PricingContextValidator(), new MetricsCalculator(),
                new ObjectMapper().findAndRegisterModules(),
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        service.setClock(CLOCK);
        service.setContractedPriceLookup(lookup);
        return service;
    }

    private static PricingContext context() {
        return PricingContext.builder()
                .customerExternalId("CUST-1")
                .quoteExternalId("Q-UNIFIED-1")
                .region("NA")
                .currency("USD")
                .durationInMonths(12)
                .pricingDate(PRICING_DATE)
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("SKU-1").quantity(120).build()))
                .build();
    }
}
