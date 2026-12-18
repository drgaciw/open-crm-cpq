package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.CostComponent;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.execution.CalculationReplayService;
import com.opencrm.pricing.execution.CalculationReplayService.ModeReplayResult;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayMode;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayOutcome;
import com.opencrm.pricing.execution.CalculationTraceController;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingAuditViews;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.WaterfallExplainService;
import com.opencrm.pricing.execution.margin.CostEvidence;
import com.opencrm.pricing.execution.margin.LineMargin;
import com.opencrm.pricing.execution.margin.MarginAssessment;
import com.opencrm.pricing.execution.margin.MarginGovernance;
import com.opencrm.pricing.execution.margin.MarginGovernance.Bc04ObserveOnlyHandoffFact;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.EncodedTrace;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.guidance.GuidanceBandDto;
import com.opencrm.pricing.guidance.GuidanceBandResolution;
import com.opencrm.pricing.guidance.GuidanceBandScope;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.optimization.EligibleOfferCatalog.CatalogOffer;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryComparisonResult;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryRankingProvider;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryStatus;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryTimeoutException;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.ComparisonPolicyProvider;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.ProviderOfferRanking;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.ProviderRankingOutput;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.QuoteCommercialStateLookup;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.TrustedQuoteMetadata;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.DiscountBreakdown;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.HardLimits;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.MarginFloorStatus;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.MultiPeriodObserveOnlyAssessment;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.ObserveOnlyMarginFact;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.waterfall.FinancialMetrics;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfall;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Shared Loop 6 acceptance suite (L6-R05) closing DRG-1023 and DRG-440 through real controller &amp; service entry
 * points, offline fixtures only (zero live model calls).
 */
@Tag("unit")
@DisplayName("DRG-1023 & DRG-440 (L6-R05) A6/A8/A10 margin, canonical advisory comparison, and 3-mode replay")
class PricingA6A8A10AcceptanceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);
    private static final Instant TRUSTED_GUARANTEE = Instant.parse("2026-07-01T00:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC);
    private static final Guidance GUIDANCE_30_40_55 =
            new Guidance(new BigDecimal("0.30"), new BigDecimal("0.40"), new BigDecimal("0.55"), "BAND-2026-Q2");
    private static final HardLimits SERVER_LIMITS_25_FLOOR = new HardLimits(
            new BigDecimal("0.25"),
            new BigDecimal("70.00"),
            new BigDecimal("150.00"),
            new BigDecimal("0.35"),
            new BigDecimal("0.25"));

    private final CommercialDiscountAndFloorEvaluator evaluator = new CommercialDiscountAndFloorEvaluator();
    private final MarginGovernance marginGovernance = new MarginGovernance();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- Blocker 3: CommercialDiscountAndFloorEvaluator & MarginGovernance ----

    @Test
    @DisplayName("A8: $100 list / $80 agreement / $72 net separates 28% total erosion and 10% discretionary")
    void discountDecompositionSeparatesTotalErosionAndDiscretionary() {
        DiscountBreakdown breakdown = evaluator.computeDiscountBreakdown(
                new BigDecimal("100.00"),
                new BigDecimal("80.00"),
                new BigDecimal("72.00"));

        assertThat(breakdown.totalReductionApplicable()).isTrue();
        assertThat(breakdown.totalReductionFromListPct()).isEqualByComparingTo("0.2800");
        assertThat(breakdown.discretionaryApplicable()).isTrue();
        assertThat(breakdown.discretionaryDiscountPct()).isEqualByComparingTo("0.1000");
    }

    @Test
    @DisplayName("Blocker 3 (A8/A6.2): $55 cost / 25% absolute floor fails $73.33 and clears $73.34 separately from 30% guidance; BC-04 keeps authority")
    void separatesPerPeriodGuidanceAndAbsoluteFloorAndHardLimitsKeepingBc04Authority() {
        TestCallers.signInUser("admin-1", "Admin");

        ObserveOnlyMarginFact at7333 = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("80.00"),
                        new BigDecimal("73.33"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.COST_BASIS,
                SERVER_LIMITS_25_FLOOR);

        ObserveOnlyMarginFact at7334 = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("80.00"),
                        new BigDecimal("73.34"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.COST_BASIS,
                SERVER_LIMITS_25_FLOOR);

        assertThat(at7333.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.BREACHED);
        assertThat(at7333.marginFloorOutcome().proven()).isTrue();
        assertThat(at7333.marginFloorOutcome().cleared()).isFalse();
        assertThat(at7333.guidanceOutcome().bandPosition()).isEqualTo(BandPosition.BELOW_FLOOR);
        assertThat(at7333.guidanceOutcome().belowGuidanceFloor()).isTrue();
        assertThat(at7333.hardLimitOutcome().absoluteMarginFloorBreached()).isTrue();
        assertThat(at7333.approvalAuthorityOwner()).isEqualTo("BC-04");
        assertThat(at7333.authorityMode()).isEqualTo("OBSERVE_ONLY");
        assertThat(at7333.authorizesPrice()).isFalse();
        assertThat(at7333.grantsApproval()).isFalse();

        // $73.34 CLEARS 25% absolute floor alone while STILL breaching 30% guidance floor!
        assertThat(at7334.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.CLEARED);
        assertThat(at7334.marginFloorOutcome().proven()).isTrue();
        assertThat(at7334.marginFloorOutcome().cleared()).isTrue();
        assertThat(at7334.hardLimitOutcome().absoluteMarginFloorBreached()).isFalse();
        assertThat(at7334.guidanceOutcome().bandPosition()).isEqualTo(BandPosition.BELOW_FLOOR);
        assertThat(at7334.guidanceOutcome().belowGuidanceFloor()).isTrue();
        assertThat(at7334.bc04FactSignals()).containsExactly("GUIDANCE_BELOW_FLOOR");
    }

    @Test
    @DisplayName("Blocker 3: missing or placeholder cost NEVER proves margin floor; non-cost hard limits still fire per period")
    void missingAndPlaceholderCostNeverProveMarginFloorAndMultiPeriodNeverHidesFailure() {
        TestCallers.signInUser("admin-1", "Admin");

        ObserveOnlyMarginFact placeholder = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("100.00"),
                        new BigDecimal("95.00"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.PLACEHOLDER,
                SERVER_LIMITS_25_FLOOR);

        assertThat(placeholder.marginSourceLabel()).isEqualTo("placeholder-non-authoritative");
        assertThat(placeholder.authoritative()).isFalse();
        assertThat(placeholder.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.UNPROVEN_PLACEHOLDER);
        assertThat(placeholder.marginFloorOutcome().proven()).isFalse();
        assertThat(placeholder.marginFloorOutcome().cleared()).isFalse();
        assertThat(placeholder.bc04FactSignals()).isEmpty();

        ObserveOnlyMarginFact placeholderHardLimit = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P2", new BigDecimal("100.00"), new BigDecimal("100.00"),
                        new BigDecimal("60.00"), null, GUIDANCE_30_40_55, null, null, 10),
                MarginSource.PLACEHOLDER,
                SERVER_LIMITS_25_FLOOR);
        assertThat(placeholderHardLimit.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.UNPROVEN_PLACEHOLDER);
        assertThat(placeholderHardLimit.hardLimitOutcome().absolutePriceFloorBreached()).isTrue();
        assertThat(placeholderHardLimit.hardLimitOutcome().maxTotalDiscountBreached()).isTrue();
        assertThat(placeholderHardLimit.hardLimitOutcome().breachedLimitCodes())
                .contains("ABSOLUTE_PRICE_FLOOR_BREACHED", "MAX_TOTAL_DISCOUNT_BREACHED");

        ObserveOnlyMarginFact missingCost = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P3", new BigDecimal("100.00"), new BigDecimal("100.00"),
                        new BigDecimal("95.00"), null, GUIDANCE_30_40_55, null, null, 10),
                MarginSource.COST_BASIS,
                SERVER_LIMITS_25_FLOOR);
        assertThat(missingCost.authoritative()).isFalse();
        assertThat(missingCost.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.UNPROVEN_MISSING_COST);
        assertThat(missingCost.marginFloorOutcome().proven()).isFalse();
        assertThat(missingCost.marginFloorOutcome().cleared()).isFalse();
        assertThat(missingCost.marginFloorOutcome().breached()).isTrue();

        MultiPeriodObserveOnlyAssessment multi = evaluator.buildObserveOnlyMultiPeriodFact(
                List.of(
                        new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("100.00"),
                                new BigDecimal("95.00"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                        new PeriodEvaluationInput("P2", new BigDecimal("100.00"), new BigDecimal("80.00"),
                                new BigDecimal("73.33"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                        new PeriodEvaluationInput("P3", new BigDecimal("100.00"), new BigDecimal("100.00"),
                                new BigDecimal("95.00"), null, GUIDANCE_30_40_55, null, null, 10)),
                MarginSource.COST_BASIS,
                SERVER_LIMITS_25_FLOOR);
        assertThat(multi.anyPeriodFloorUnprovenOrBreached()).isTrue();
        assertThat(multi.anyPeriodHardLimitBreached()).isTrue();
        assertThat(multi.failingPeriodIds()).containsExactly("P2", "P3");
        assertThat(multi.approvalAuthorityOwner()).isEqualTo("BC-04");
    }

    @Test
    @DisplayName("Arch finding: MarginGovernance BC-04 handoff derives role strictly from SecurityContext and prevents cost exposure for non-Admin")
    void marginGovernancePreventsCostExposureInReasonsForNonAdmin() {
        MarginAssessment assessment = MarginAssessment.builder()
                .source(MarginSource.COST_BASIS.wireValue())
                .quoteMarginFraction(new BigDecimal("0.2361"))
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0)
                        .productExternalId("SKU-CORE")
                        .marginFraction(new BigDecimal("0.2361"))
                        .missingCostReason("COST_CURRENCY_MISMATCH")
                        .unitCost(CostEvidence.builder().unitCost(new BigDecimal("55.00")).currency("EUR").build())
                        .build()))
                .build();

        TestCallers.signInUser("admin-1", "Admin");
        Bc04ObserveOnlyHandoffFact placeholderHandoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment, MarginSource.PLACEHOLDER, List.of("MARGIN_BELOW_FLOOR"));
        assertThat(placeholderHandoff.marginSource()).isEqualTo("placeholder-non-authoritative");
        assertThat(placeholderHandoff.authoritative()).isFalse();
        assertThat(placeholderHandoff.marginFloorProven()).isFalse();
        assertThat(placeholderHandoff.canRouteMarginApproval()).isFalse();
        assertThat(placeholderHandoff.approvalReasons()).isEmpty();

        TestCallers.signInUser("sales-1", "CPQ.User");
        Bc04ObserveOnlyHandoffFact salesHandoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment,
                MarginSource.COST_BASIS,
                List.of("COST_CURRENCY_MISMATCH: SKU-CORE (cost EUR, price USD)", "MARGIN_BELOW_FLOOR", "VOLUME_DISCOUNT"));
        assertThat(salesHandoff.costRedacted()).isTrue();
        assertThat(salesHandoff.quoteMarginFraction()).isNull();
        assertThat(salesHandoff.lines().get(0).marginFraction()).isNull();
        assertThat(salesHandoff.lines().get(0).missingCostReason()).isNull();
        assertThat(salesHandoff.approvalReasons()).containsExactly("POLICY_REVIEW_REQUIRED", "VOLUME_DISCOUNT");
        assertThat(salesHandoff.approvalReasons().toString()).doesNotContain("EUR", "COST_", "MARGIN_");
    }

    // ---- Blocker 1 + Blocker 2 + Early Re-Review: PriceOptimizationController & PriceAdvisoryComparisonService ----

    @Test
    @DisplayName("Blocker 1 & 2: PriceOptimizationController rejects forged hardLimits/revision/snapshot (400), enforces ADR-015, binds offers per actual SKU/line, and defeats $72-under-$80 provider attack")
    void realPriceOptimizationControllerEnforcesServerPolicyPerLineSkuBindingAndDefeats72Attack() throws Exception {
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CustomerRepository customers = mock(CustomerRepository.class);
        GuidanceBandService guidanceBands = mock(GuidanceBandService.class);
        CostBasisLookup costLookup = mock(CostBasisLookup.class);
        ContractedPriceLookup contractedLookup = mock(ContractedPriceLookup.class);
        PriceOptimizationService legacyOptimization = mock(PriceOptimizationService.class);

        when(customers.findByExternalIdAndDeletedFalse("CUST-1")).thenReturn(Optional.of(
                Customer.builder().externalId("CUST-1").segment(CustomerSegment.MID_MARKET).build()));
        when(contractedLookup.find("CUST-1", "SKU-A", "USD", AS_OF)).thenReturn(Optional.of(
                new ContractedPriceDto("cp-1", "CUST-1", "SKU-A", "USD", new BigDecimal("80.00"),
                        AS_OF.minusDays(10), AS_OF.plusDays(90), "AGR-1", Instant.parse("2026-06-01T00:00:00Z"))));
        when(contractedLookup.find("CUST-1", "SKU-B", "USD", AS_OF)).thenReturn(Optional.empty());
        // Line 0 (SKU-A) cost = $55.00; Line 1 (SKU-B) cost = $120.00 (proves SKU-B never falls back to line 0!)
        when(costLookup.find("SKU-A", AS_OF)).thenReturn(Optional.of(
                new UnitCost("SKU-A", "SEAT", new BigDecimal("55.00"), "USD", AS_OF, 1L,
                        Map.of(CostComponent.DIRECT, new BigDecimal("40.00"),
                                CostComponent.COST_TO_SERVE, new BigDecimal("15.00")))));
        when(costLookup.find("SKU-B", AS_OF)).thenReturn(Optional.of(
                new UnitCost("SKU-B", "SEAT", new BigDecimal("120.00"), "USD", AS_OF, 1L,
                        Map.of(CostComponent.DIRECT, new BigDecimal("120.00")))));

        GuidanceBandDto bandA = GuidanceBandDto.builder()
                .floorPct(new BigDecimal("0.30")).targetPct(new BigDecimal("0.40")).ceilingPct(new BigDecimal("0.55"))
                .effectiveFrom(AS_OF.minusDays(10)).effectiveTo(AS_OF.plusDays(30)).bandSetVersion("BAND-A-v2").build();
        GuidanceBandDto bandB = GuidanceBandDto.builder()
                .floorPct(new BigDecimal("0.30")).targetPct(new BigDecimal("0.40")).ceilingPct(new BigDecimal("0.55"))
                .effectiveFrom(AS_OF.minusDays(10)).effectiveTo(AS_OF.plusDays(30)).bandSetVersion("BAND-B-v1").build();
        when(guidanceBands.getGuidanceBand(CustomerSegment.MID_MARKET, "SKU-A", BigDecimal.TEN, AS_OF))
                .thenReturn(GuidanceBandResolution.found(bandA, GuidanceBandScope.PRODUCT));
        when(guidanceBands.getGuidanceBand(CustomerSegment.MID_MARKET, "SKU-B", BigDecimal.valueOf(5), AS_OF))
                .thenReturn(GuidanceBandResolution.found(bandB, GuidanceBandScope.PRODUCT));

        PricingResult multiLinePriced = PricingResult.builder()
                .success(true)
                .approvalState("PENDING")
                .approvalTier("DEAL_DESK")
                .explanationCodes(List.of("MARGIN_BELOW_FLOOR"))
                .lineResults(List.of(
                        PricingLineResult.builder().productExternalId("SKU-A").quantity(10)
                                .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("72.00"))
                                .finalPrice(new BigDecimal("720.00")).build(),
                        PricingLineResult.builder().productExternalId("SKU-B").quantity(5)
                                .listPrice(new BigDecimal("200.00")).unitPrice(new BigDecimal("180.00"))
                                .finalPrice(new BigDecimal("900.00")).build()))
                .build();
        when(executionService.simulate(any(PricingContext.class), any())).thenReturn(multiLinePriced);

        ComparisonPolicyProvider serverPolicy = (cust, seg, sku, ccy, dt) ->
                "SKU-B".equals(sku)
                        ? Optional.of(new HardLimits(new BigDecimal("0.25"), new BigDecimal("150.00"),
                                new BigDecimal("300.00"), new BigDecimal("0.30"), new BigDecimal("0.30")))
                        : Optional.of(SERVER_LIMITS_25_FLOOR);

        // Server-owned revision (3) and price guarantee (trusted, NEVER fabricated +30d!)
        QuoteCommercialStateLookup trustedQuoteState = (q, c) -> new TrustedQuoteMetadata(3, TRUSTED_GUARANTEE);

        EligibleOfferCatalog catalog = (cust, seg, skus, ccy, date) -> List.of(
                new CatalogOffer("OFFER-80", "v2", "SKU-A", "USD", new BigDecimal("80.00"),
                        CustomerSegment.MID_MARKET, true, false, AS_OF.minusDays(10), AS_OF.plusDays(30)),
                // SKU-B offer at $170 clears SKU-B's $120/25% floor ($160) -> MUST bind to lineIndex=1!
                new CatalogOffer("OFFER-B-170", "v1", "SKU-B", "USD", new BigDecimal("170.00"),
                        CustomerSegment.MID_MARKET, true, false, AS_OF.minusDays(10), AS_OF.plusDays(30)),
                // SKU-B offer at $155 would pass line 0's $55 cost, but FAILS SKU-B's actual $120/25% floor ($160)!
                new CatalogOffer("OFFER-B-155-FAIL", "v1", "SKU-B", "USD", new BigDecimal("155.00"),
                        CustomerSegment.MID_MARKET, true, false, AS_OF.minusDays(10), AS_OF.plusDays(30)),
                // SKU not on quote -> MUST be excluded as OFFER_SKU_NOT_ON_QUOTE!
                new CatalogOffer("OFFER-UNRELATED", "v1", "SKU-Z", "USD", new BigDecimal("90.00"),
                        CustomerSegment.MID_MARKET, true, false, AS_OF.minusDays(10), AS_OF.plusDays(30)),
                // Below SKU-A 25% floor ($72 < $73.34) -> MUST be excluded BEFORE ranking!
                new CatalogOffer("OFFER-72-BELOW-FLOOR", "v1", "SKU-A", "USD", new BigDecimal("72.00"),
                        CustomerSegment.MID_MARKET, true, false, AS_OF.minusDays(10), AS_OF.plusDays(30)));

        // Malicious offline fixture attempts $72 under eligible $80 ID "OFFER-80", duplicates "OFFER-80" (B2),
        // and injects excluded offers!
        AdvisoryRankingProvider maliciousProvider = input -> new ProviderRankingOutput(
                "offline-fixture-tamper-test",
                input.quoteRevision(),
                input.commercialDigest(),
                List.of(
                        new ProviderOfferRanking("OFFER-80", "v2", new BigDecimal("72.00"), new BigDecimal("0.94")),
                        new ProviderOfferRanking("OFFER-80", "v2", new BigDecimal("80.00"), new BigDecimal("0.50")),
                        new ProviderOfferRanking("OFFER-72-BELOW-FLOOR", "v1", new BigDecimal("72.00"), new BigDecimal("0.99")),
                        new ProviderOfferRanking("OFFER-B-155-FAIL", "v1", new BigDecimal("155.00"), new BigDecimal("0.95")),
                        new ProviderOfferRanking("OFFER-B-170", "v1", new BigDecimal("170.00"), new BigDecimal("0.82"))));

        String validRequestJson = """
                {
                  "customerExternalId": "CUST-1",
                  "quoteExternalId": "Q-440",
                  "currency": "USD",
                  "durationInMonths": 12,
                  "pricingDate": "2026-06-15",
                  "lines": [
                    {"productExternalId": "SKU-A", "quantity": 10},
                    {"productExternalId": "SKU-B", "quantity": 5}
                  ]
                }
                """;

        // 1) ADR-015 disabled CANNOT be bypassed; server revision (3) and trusted guarantee preserved
        PriceAdvisoryComparisonService disabledSvc = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, serverPolicy, trustedQuoteState, maliciousProvider, FIXED_CLOCK, false);
        PriceOptimizationController disabledController = new PriceOptimizationController(legacyOptimization);
        disabledController.setComparisonService(disabledSvc);
        MockMvc disabledMvc = MockMvcBuilders.standaloneSetup(disabledController).build();

        TestCallers.signInUser("admin-1", "Admin");
        disabledMvc.perform(post("/api/v1/pricing/optimize/compare")
                        .contentType(MediaType.APPLICATION_JSON).content(validRequestJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED_BY_POLICY"))
                .andExpect(jsonPath("$.data.quoteRevision").value(3))
                .andExpect(jsonPath("$.data.preservedPriceGuaranteeEndsAt").value(TRUSTED_GUARANTEE.toString()))
                .andExpect(jsonPath("$.data.lineMarginFacts.length()").value(2));

        // 2) Caller attempting to pass hardLimits OR baseRevisionNumber OR calculatedNetUnitPrice -> 400 MALFORMED_REQUEST!
        for (String forgedField : List.of(
                "\"hardLimits\": {\"absoluteMarginMinPct\": 0.01}",
                "\"baseRevisionNumber\": 99",
                "\"calculatedNetUnitPrice\": 72.00")) {
            String forged = """
                    {
                      "customerExternalId": "CUST-1",
                      "currency": "USD",
                      "durationInMonths": 12,
                      "pricingDate": "2026-06-15",
                      %s,
                      "lines": [{"productExternalId": "SKU-A", "quantity": 10}]
                    }
                    """.formatted(forgedField);
            disabledMvc.perform(post("/api/v1/pricing/optimize/compare")
                            .contentType(MediaType.APPLICATION_JSON).content(forged))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
        }

        // 3) Enabled with offline fixture: defeats $72-under-$80, enforces SKU-B line-1 floor, returns canonical ONLY!
        PriceAdvisoryComparisonService enabledSvc = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, serverPolicy, trustedQuoteState, maliciousProvider, FIXED_CLOCK, true);
        PriceOptimizationController enabledController = new PriceOptimizationController(legacyOptimization);
        enabledController.setComparisonService(enabledSvc);
        MockMvc enabledMvc = MockMvcBuilders.standaloneSetup(enabledController).build();

        enabledMvc.perform(post("/api/v1/pricing/optimize/compare")
                        .contentType(MediaType.APPLICATION_JSON).content(validRequestJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RANKED"))
                .andExpect(jsonPath("$.data.canonicalValuesEnforced").value(true))
                .andExpect(jsonPath("$.data.tamperedProviderPricesIgnored").value(1))
                .andExpect(jsonPath("$.data.rankedAlternatives.length()").value(2))
                .andExpect(jsonPath("$.data.rankedAlternatives[0].offerId").value("OFFER-80"))
                .andExpect(jsonPath("$.data.rankedAlternatives[0].boundLineIndex").value(0))
                .andExpect(jsonPath("$.data.rankedAlternatives[0].canonicalUnitPrice").value(80.0))
                .andExpect(jsonPath("$.data.rankedAlternatives[0].providerPriceMismatchCorrected").value(true))
                .andExpect(jsonPath("$.data.rankedAlternatives[1].offerId").value("OFFER-B-170"))
                .andExpect(jsonPath("$.data.rankedAlternatives[1].boundLineIndex").value(1))
                .andExpect(jsonPath("$.data.rankedAlternatives[1].canonicalUnitPrice").value(170.0))
                .andExpect(jsonPath("$.data.excludedOffers.length()").value(3));

        // 4) Separate comparison revision derives base=3 -> comparison=4 from trusted server state
        enabledMvc.perform(post("/api/v1/pricing/optimize/compare/revision")
                        .contentType(MediaType.APPLICATION_JSON).content(validRequestJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseRevisionNumber").value(3))
                .andExpect(jsonPath("$.data.comparisonRevisionNumber").value(4))
                .andExpect(jsonPath("$.data.mutatedBaseRevision").value(false))
                .andExpect(jsonPath("$.data.untouchedBaseSummary.priceGuaranteeEndsAt").value(TRUSTED_GUARANTEE.toString()));

        // 5) Production default (offerCatalog == null) generates server-authorized current alternatives from GuidanceBand + CostBasis!
        PriceAdvisoryComparisonService prodDefaultSvc = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, null, serverPolicy, QuoteCommercialStateLookup.unrecorded(),
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider(), FIXED_CLOCK, true);
        AdvisoryComparisonRequest req = new AdvisoryComparisonRequest(
                "CUST-1", "USD", 12, AS_OF, "Q-440", "NA", null,
                List.of(new PriceOptimizationRequest.Line("SKU-A", 10, null, null),
                        new PriceOptimizationRequest.Line("SKU-B", 5, null, null)));
        AdvisoryComparisonResult generated = prodDefaultSvc.compare(req);
        assertThat(generated.status()).isEqualTo(AdvisoryStatus.RANKED);
        // No fabricated +30d guarantee when unrecorded!
        assertThat(generated.preservedPriceGuaranteeEndsAt()).isNull();
        assertThat(generated.rankedAlternatives()).isNotEmpty();
        assertThat(generated.rankedAlternatives()).extracting(a -> a.offerVersion())
                .contains("BAND-A-v2", "BAND-B-v1");

        // 6) Fail closed with INSUFFICIENT_EVIDENCE when server hard-limit policy is missing or margin source is PLACEHOLDER!
        PriceAdvisoryComparisonService missingPolicySvc = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, ComparisonPolicyProvider.none(), trustedQuoteState,
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider(), FIXED_CLOCK, true);
        assertThat(missingPolicySvc.compare(req).status()).isEqualTo(AdvisoryStatus.INSUFFICIENT_EVIDENCE);

        PriceAdvisoryComparisonService placeholderSvc = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.PLACEHOLDER, null, serverPolicy, trustedQuoteState,
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider(), FIXED_CLOCK, true);
        assertThat(placeholderSvc.compare(req).status()).isEqualTo(AdvisoryStatus.INSUFFICIENT_EVIDENCE);

        // 7) Digest changes whenever limits, offer versions, approvals, or guarantee change (prevents stale reuse!)
        ComparisonPolicyProvider stricterPolicy = (cust, seg, sku, ccy, dt) -> Optional.of(new HardLimits(
                new BigDecimal("0.26"), new BigDecimal("70.00"), new BigDecimal("150.00"),
                new BigDecimal("0.35"), new BigDecimal("0.25")));
        QuoteCommercialStateLookup differentGuarantee = (q, c) -> new TrustedQuoteMetadata(3, TRUSTED_GUARANTEE.plusSeconds(3600));
        AdvisoryComparisonResult baseRes = enabledSvc.compare(req);
        String digestStricterLimits = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, stricterPolicy, trustedQuoteState, maliciousProvider, FIXED_CLOCK, false)
                .compare(req).commercialDigest();
        String digestDifferentGuarantee = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, serverPolicy, differentGuarantee, maliciousProvider, FIXED_CLOCK, false)
                .compare(req).commercialDigest();
        assertThat(digestStricterLimits).isNotEqualTo(baseRes.commercialDigest());
        assertThat(digestDifferentGuarantee).isNotEqualTo(baseRes.commercialDigest());
    }

    @Test
    @DisplayName("A6.1: timeout, provider failure, and stale replay preserve exact price, approvals, and trusted guarantee with zero cost text")
    void timeoutFailureAndStaleReplayPreserveDeterministicStateWithZeroCostLeakage() {
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CustomerRepository customers = mock(CustomerRepository.class);
        GuidanceBandService guidanceBands = mock(GuidanceBandService.class);
        CostBasisLookup costLookup = mock(CostBasisLookup.class);
        ContractedPriceLookup contractedLookup = mock(ContractedPriceLookup.class);

        when(customers.findByExternalIdAndDeletedFalse("CUST-1")).thenReturn(Optional.of(
                Customer.builder().externalId("CUST-1").segment(CustomerSegment.MID_MARKET).build()));
        when(contractedLookup.find(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(costLookup.find("SKU-CORE", AS_OF)).thenReturn(Optional.of(
                new UnitCost("SKU-CORE", "SEAT", new BigDecimal("55.00"), "USD", AS_OF, 1L,
                        Map.of(CostComponent.DIRECT, new BigDecimal("55.00")))));
        when(guidanceBands.getGuidanceBand(any(), any(), any(), any())).thenReturn(GuidanceBandResolution.notFound("none"));
        when(executionService.simulate(any(PricingContext.class), any())).thenReturn(PricingResult.builder()
                .success(true).approvalState("PENDING").approvalTier("DEAL_DESK")
                .explanationCodes(List.of("MARGIN_BELOW_FLOOR"))
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10)
                        .listPrice(new BigDecimal("100.00")).finalPrice(new BigDecimal("720.00")).build()))
                .build());

        EligibleOfferCatalog catalog = (c, s, p, ccy, d) -> List.of(
                new CatalogOffer("OFFER-80", "v1", "SKU-CORE", "USD", new BigDecimal("80.00"),
                        null, true, false, AS_OF.minusDays(5), AS_OF.plusDays(30)));
        ComparisonPolicyProvider policy = (c, s, sku, ccy, d) -> Optional.of(SERVER_LIMITS_25_FLOOR);
        QuoteCommercialStateLookup quoteState = (q, c) -> new TrustedQuoteMetadata(3, TRUSTED_GUARANTEE);
        AdvisoryComparisonRequest req = new AdvisoryComparisonRequest(
                "CUST-1", "USD", 12, AS_OF, "Q-TIMEOUT", "NA", null,
                List.of(new PriceOptimizationRequest.Line("SKU-CORE", 10, null, null)));

        TestCallers.signInUser("sales-1", "CPQ.User");

        AdvisoryComparisonResult timedOut = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, policy, quoteState, input -> {
                    throw new AdvisoryTimeoutException("secret unitCost=55.00");
                }, FIXED_CLOCK, true).compare(req);
        assertThat(timedOut.status()).isEqualTo(AdvisoryStatus.ADVISORY_TIMEOUT);
        assertThat(timedOut.statusDetail()).doesNotContain("55.00", "unitCost");
        assertThat(timedOut.preservedCalculatedNetUnitPrice()).isEqualByComparingTo("72.00");
        assertThat(timedOut.preservedApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(timedOut.preservedPriceGuaranteeEndsAt()).isEqualTo(TRUSTED_GUARANTEE);

        AdvisoryComparisonResult stale = new PriceAdvisoryComparisonService(
                executionService, customers, guidanceBands, costLookup, contractedLookup, evaluator,
                MarginSource.COST_BASIS, catalog, policy, quoteState, input -> new ProviderRankingOutput(
                        "offline-fixture", input.quoteRevision(), "sha256:stale-digest", List.of()),
                FIXED_CLOCK, true).compare(req);
        assertThat(stale.status()).isEqualTo(AdvisoryStatus.STALE_ADVISORY_REPLAY);
        assertThat(stale.rankedAlternatives()).isEmpty();
        assertThat(stale.preservedCalculatedNetUnitPrice()).isEqualByComparingTo("72.00");
        assertThat(stale.preservedPriceGuaranteeEndsAt()).isEqualTo(TRUSTED_GUARANTEE);
    }

    // ---- Blocker 1 + Blocker 4 + Early Re-Review: CalculationReplayService & CalculationTraceController ----

    @Test
    @DisplayName("Blocker 4 (A10/T23): cost-only change produces ZERO Sales-visible diff rows (MATCH) while Admin sees MISMATCH")
    void costOnlyChangeProducesZeroSalesVisibleDiffRowsWhileAdminSeesDiff() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);

        PricingResult recordedWithOldCost = PricingResult.builder()
                .success(true).approvalState("PENDING").approvalTier("DEAL_DESK")
                .explanationCodes(List.of("MARGIN_BELOW_FLOOR"))
                .financialMetrics(FinancialMetrics.builder()
                        .tcv(new BigDecimal("800.00"))
                        .marginFraction(new BigDecimal("0.3125"))
                        .estimatedMarginPct(new BigDecimal("31.25")).build())
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10)
                        .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("80.00")).finalPrice(new BigDecimal("800.00"))
                        .metadata(Map.of("lineId", "L-1", "unitCost", new BigDecimal("55.00"),
                                "marginFraction", new BigDecimal("0.3125"))).build()))
                .build();

        PricingResult replayedWithNewCostOnly = PricingResult.builder()
                .success(true).approvalState("PENDING").approvalTier("DEAL_DESK")
                .explanationCodes(List.of("COST_CURRENCY_MISMATCH: SKU-CORE (cost EUR, price USD)"))
                .financialMetrics(FinancialMetrics.builder()
                        .tcv(new BigDecimal("800.00"))
                        .marginFraction(new BigDecimal("0.2500"))
                        .estimatedMarginPct(new BigDecimal("25.00")).build())
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10)
                        .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("80.00")).finalPrice(new BigDecimal("800.00"))
                        .metadata(Map.of("lineId", "L-1", "unitCost", new BigDecimal("60.00"),
                                "marginFraction", new BigDecimal("0.2500"))).build()))
                .build();

        CalculationTrace trace = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, "c".repeat(64), "pb:1", "rs:1",
                Instant.parse("2026-06-01T10:00:00Z"), "Z",
                PricingContext.builder().customerExternalId("CUST-1").quoteExternalId("Q-COST-ONLY").currency("USD")
                        .lineItems(List.of(PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(10).build()))
                        .build(),
                null, Map.of(), recordedWithOldCost);
        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        PricingAuditLog baseAudit = PricingAuditLog.builder()
                .id(50L).uuid("u-50").quoteExternalId("Q-COST-ONLY").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(recordedWithOldCost))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED)
                .traceSha256(encoded.sha256()).procedureVersion("rs:1").build();
        PricingAuditLog costChangedAudit = PricingAuditLog.builder()
                .id(51L).uuid("u-51").quoteExternalId("Q-COST-ONLY").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(replayedWithNewCostOnly))
                .procedureVersion("rs:1").build();
        when(auditRepo.findById(50L)).thenReturn(Optional.of(baseAudit));
        when(auditRepo.findById(51L)).thenReturn(Optional.of(costChangedAudit));
        when(executionService.replay(any(CalculationTrace.class)))
                .thenReturn(new PricingExecutionService.ReplayedCalculation(replayedWithNewCostOnly, "rs:1"));

        TestCallers.signInUser("sales-rep", "CPQ.User");
        ModeReplayResult salesPinned = replayService.replay(50L, ReplayMode.PINNED_VERSION_REEVALUATION);
        assertThat(salesPinned.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(salesPinned.differences()).isEmpty();
        assertThat(salesPinned.disambiguatedLineDifferences()).isEmpty();
        assertThat(salesPinned.costRedacted()).isTrue();
        assertThat(MAPPER.writeValueAsString(salesPinned)).doesNotContain("unitCost", "marginFraction", "55.00", "60.00", "EUR");

        ModeReplayResult salesCompare = replayService.compareAuditRevisions(50L, 51L);
        assertThat(salesCompare.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(salesCompare.differences()).isEmpty();
        assertThat(salesCompare.disambiguatedLineDifferences()).isEmpty();

        CalculationReplayResult rawDiff = new CalculationReplayResult(
                50L, "u-50", CalculationReplayResult.Outcome.MISMATCH, null, "pb:1", "rs:1", "rs:1", 2,
                List.of(new CalculationReplayResult.ElementDifference(
                        "lineResults[0]",
                        CalculationTraceCodec.exactTreeReader(MAPPER).readTree(
                                "{\"finalPrice\":800.00,\"metadata\":{\"unitCost\":55.00,\"keep\":\"ok\"}}"),
                        CalculationTraceCodec.exactTreeReader(MAPPER).readTree(
                                "{\"finalPrice\":800.00,\"metadata\":{\"unitCost\":60.00,\"keep\":\"ok\"}}"))));
        CalculationReplayResult redactedForSales = PricingAuditViews.redactReplayResultForCaller(rawDiff);
        assertThat(redactedForSales.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(redactedForSales.differences()).isEmpty();

        TestCallers.signInUser("admin-1", "Admin");
        ModeReplayResult adminPinned = replayService.replay(50L, ReplayMode.PINNED_VERSION_REEVALUATION);
        assertThat(adminPinned.outcome()).isEqualTo(ReplayOutcome.MISMATCH);
        assertThat(adminPinned.costRedacted()).isFalse();
        assertThat(adminPinned.disambiguatedLineDifferences()).hasSize(1);
    }

    @Test
    @DisplayName("Early re-review: SHA verified BEFORE execution, procedure drift returns INCOMPLETE_EVIDENCE even with identical prices, unrelated quotes rejected (422)")
    void replayVerifiesShaBeforeExecutionMarksProcedureDriftIncompleteAndRejectsUnrelatedQuotes() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);

        PricingResult result = PricingResult.builder()
                .success(true)
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10).finalPrice(new BigDecimal("800.00")).build()))
                .build();
        CalculationTrace trace = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, "a".repeat(64), "pb:v1", "rs:v1",
                Instant.parse("2026-06-01T10:00:00Z"), "Z",
                PricingContext.builder().customerExternalId("CUST-1").quoteExternalId("Q-1").currency("USD")
                        .lineItems(List.of(PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(10).build()))
                        .build(),
                null, Map.of(), result);
        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        // 1) Tampered SHA-256 fails closed BEFORE any execution in ALL 3 modes!
        PricingAuditLog tampered = PricingAuditLog.builder()
                .id(60L).uuid("u-60").quoteExternalId("Q-1").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(result))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED)
                .traceSha256("0".repeat(64)).procedureVersion("rs:v1").build();
        when(auditRepo.findById(60L)).thenReturn(Optional.of(tampered));

        TestCallers.signInUser("admin-1", "Admin");
        for (ReplayMode mode : ReplayMode.values()) {
            assertThatThrownBy(() -> replayService.replay(60L, mode))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                            .isEqualTo("TRACE_INTEGRITY_MISMATCH"));
        }
        verify(executionService, never()).replay(any());
        verify(executionService, never()).simulate(any());

        // 2) Procedure drift (rs:v1 -> rs:v2) with IDENTICAL prices MUST return INCOMPLETE_EVIDENCE (never MATCH!)
        PricingAuditLog validQ1 = PricingAuditLog.builder()
                .id(61L).uuid("u-61").quoteExternalId("Q-1").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(result))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED)
                .traceSha256(encoded.sha256()).procedureVersion("rs:v1").build();
        when(auditRepo.findById(61L)).thenReturn(Optional.of(validQ1));
        when(executionService.replay(any(CalculationTrace.class)))
                .thenReturn(new PricingExecutionService.ReplayedCalculation(result, "rs:v2"));

        ModeReplayResult drifted = replayService.replay(61L, ReplayMode.PINNED_VERSION_REEVALUATION);
        assertThat(drifted.outcome()).isEqualTo(ReplayOutcome.INCOMPLETE_EVIDENCE);
        assertThat(drifted.missingHistoricalInputs()).contains("PINNED_RULE_ARTIFACT_SNAPSHOT_DRIFT");
        assertThat(drifted.differences()).isEmpty();

        // 3) compareAuditRevisions rejects unrelated quote IDs (Q-1 vs Q-OTHER) with 422 UNRELATED_AUDIT_REVISIONS!
        PricingAuditLog otherQuote = PricingAuditLog.builder()
                .id(62L).uuid("u-62").quoteExternalId("Q-OTHER").customerExternalId("CUST-2")
                .outputSnapshot(MAPPER.writeValueAsString(result)).build();
        when(auditRepo.findById(62L)).thenReturn(Optional.of(otherQuote));
        assertThatThrownBy(() -> replayService.compareAuditRevisions(61L, 62L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo("UNRELATED_AUDIT_REVISIONS"));
    }

    @Test
    @DisplayName("Blocker 1 + Arch Findings: CalculationTraceController wires 3-mode replay (Mode 1 INCOMPLETE_EVIDENCE, Mode 3 changed terms on separate revision) and identical-SKU line explain")
    void realCalculationTraceControllerWiresThreeModesIncompleteEvidenceChangedTermsAndIdenticalSkuExplain() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);
        WaterfallExplainService explainService = new WaterfallExplainService(auditRepo, MAPPER);

        CalculationTraceController controller = new CalculationTraceController(replayService);
        controller.setWaterfallExplainService(explainService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        PricingLineResult line0 = PricingLineResult.builder()
                .productExternalId("SKU-CORE").quantity(10)
                .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("80.00")).finalPrice(new BigDecimal("800.00"))
                .metadata(Map.of("lineId", "seat-primary", "policyRule", "RULE-VOL-20")).build();
        PricingLineResult line1 = PricingLineResult.builder()
                .productExternalId("SKU-CORE").quantity(5)
                .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("72.00")).finalPrice(new BigDecimal("360.00"))
                .metadata(Map.of("lineId", "seat-expansion", "policyRule", "RULE-DISC-28")).build();
        PricingResult recorded = PricingResult.builder()
                .success(true).approvalState("PENDING").approvalTier("DEAL_DESK")
                .lineResults(List.of(line0, line1))
                .waterfall(PricingWaterfall.builder().steps(List.of(
                        PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE).lineIndex(0)
                                .productExternalId("SKU-CORE").description("Primary seats")
                                .amount(new BigDecimal("800.00")).runningTotal(new BigDecimal("800.00")).build(),
                        PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE).lineIndex(1)
                                .productExternalId("SKU-CORE").description("MARGIN_BELOW_FLOOR unitCost=55")
                                .reason("COST_MISSING: SKU-CORE")
                                .amount(new BigDecimal("360.00")).runningTotal(new BigDecimal("360.00")).build()))
                        .build())
                .build();
        PricingContext ctx = PricingContext.builder()
                .customerExternalId("CUST-1").quoteExternalId("Q-T23").currency("USD").region("NA").durationInMonths(12)
                .pricingDate(LocalDate.of(2026, 6, 1))
                .lineItems(List.of(
                        PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(10)
                                .metadata(Map.of("lineId", "seat-primary")).build(),
                        PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(5)
                                .metadata(Map.of("lineId", "seat-expansion")).build()))
                .build();
        CalculationTrace trace = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, "a".repeat(64), "pb:v1", "rs:v1",
                Instant.parse("2026-06-01T10:00:00Z"), "Z", ctx, null, Map.of(), recorded);
        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        PricingAuditLog capturedAudit = PricingAuditLog.builder()
                .id(42L).uuid("audit-42").quoteExternalId("Q-T23").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(recorded))
                .waterfallTrace(MAPPER.writeValueAsString(recorded.getWaterfall()))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED)
                .traceSha256(encoded.sha256()).procedureVersion("rs:v1").priceBookVersion("pb:v1").build();
        PricingAuditLog overflowAudit = PricingAuditLog.builder()
                .id(43L).uuid("audit-43").quoteExternalId("Q-T23").customerExternalId("CUST-1")
                .outputSnapshot(MAPPER.writeValueAsString(recorded))
                .calculationTrace(new CalculationTraceCodec(MAPPER).encode(trace.header()).bytes())
                .traceStatus(TraceStatus.OVERFLOW).build();
        when(auditRepo.findById(42L)).thenReturn(Optional.of(capturedAudit));
        when(auditRepo.findById(43L)).thenReturn(Optional.of(overflowAudit));

        TestCallers.signInUser("admin-1", "Admin");
        mvc.perform(post("/api/v1/pricing/traces/42/replay/modes/STORED_EVIDENCE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("MATCH"))
                .andExpect(jsonPath("$.data.sha256Verified").value(true))
                .andExpect(jsonPath("$.data.disambiguatedLineKeys[0]").value("0:SKU-CORE#seat-primary"))
                .andExpect(jsonPath("$.data.disambiguatedLineKeys[1]").value("1:SKU-CORE#seat-expansion"));

        mvc.perform(post("/api/v1/pricing/traces/43/replay/modes/STORED_EVIDENCE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("INCOMPLETE_EVIDENCE"))
                .andExpect(jsonPath("$.data.missingHistoricalInputs[0]").value("CALCULATION_TRACE_STATUS_OVERFLOW"));
        verify(executionService, never()).replay(any());
        verify(executionService, never()).simulate(any());

        PricingLineResult changedLine1 = PricingLineResult.builder()
                .productExternalId("SKU-CORE").quantity(8)
                .listPrice(new BigDecimal("100.00")).unitPrice(new BigDecimal("80.00")).finalPrice(new BigDecimal("640.00"))
                .metadata(Map.of("lineId", "seat-expansion", "policyRule", "RULE-VOL-20")).build();
        PricingResult simulatedChangedTerms = PricingResult.builder()
                .success(true).approvalState("APPROVED")
                .lineResults(List.of(line0, changedLine1))
                .waterfall(recorded.getWaterfall()).build();
        when(executionService.simulate(any(PricingContext.class))).thenReturn(simulatedChangedTerms);

        String changedTermsBody = """
                {
                  "baseRevisionNumber": 2,
                  "pricingDate": "2026-07-01",
                  "durationInMonths": 24,
                  "lineOverrides": [{"lineIndex": 1, "quantity": 8}]
                }
                """;
        mvc.perform(post("/api/v1/pricing/traces/42/replay/modes/CURRENT_CATALOG_COMPARISON")
                        .contentType(MediaType.APPLICATION_JSON).content(changedTermsBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("MISMATCH"))
                .andExpect(jsonPath("$.data.baseRevisionNumber").value(2))
                .andExpect(jsonPath("$.data.comparisonRevisionNumber").value(3))
                .andExpect(jsonPath("$.data.mutatedRecordedAudit").value(false))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences.length()").value(1))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences[0].lineKey").value("1:SKU-CORE#seat-expansion"))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences[0].oldNet").value(360.0))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences[0].newNet").value(640.0))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences[0].governingRule").value("RULE-VOL-20"))
                .andExpect(jsonPath("$.data.disambiguatedLineDifferences[0].approvalImpact").value("PENDING:DEAL_DESK -> APPROVED"));

        ArgumentCaptor<PricingContext> simCaptor = ArgumentCaptor.forClass(PricingContext.class);
        verify(executionService, times(1)).simulate(simCaptor.capture());
        assertThat(simCaptor.getValue().getPricingDate()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(simCaptor.getValue().getDurationInMonths()).isEqualTo(24);
        assertThat(simCaptor.getValue().getLineItems().get(1).getQuantity()).isEqualTo(8);

        TestCallers.signInUser("sales-rep", "CPQ.User");
        mvc.perform(get("/api/v1/pricing/traces/42/lines").param("quoteExternalId", "Q-T23"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].lineKey").value("0:SKU-CORE#seat-primary"))
                .andExpect(jsonPath("$.data[1].lineKey").value("1:SKU-CORE#seat-expansion"))
                .andExpect(jsonPath("$.data[1].waterfall.steps[0].description").value("POLICY_REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.data[1].waterfall.steps[0].reason").value("POLICY_REVIEW_REQUIRED"));
        verify(auditRepo, never()).save(any());
    }

    // ---- Architect Review B1-B4 Targeted Regression Tests ----

    @Test
    @DisplayName("B1: MarginGovernance returns authoritative=false when any cost is missing or assessment is null/empty")
    void marginGovernanceAuthoritativeFalseOnMissingCostOrEmptyAssessment() {
        TestCallers.signInUser("admin-1", "Admin");

        MarginAssessment missingCost = MarginAssessment.builder()
                .source(MarginSource.COST_BASIS.wireValue())
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0).productExternalId("SKU-CORE")
                        .missingCostReason("COST_MISSING").build()))
                .build();
        Bc04ObserveOnlyHandoffFact missingFact = marginGovernance.toObserveOnlyBc04Facts(
                missingCost, MarginSource.COST_BASIS, List.of("COST_MISSING: SKU-CORE"));
        assertThat(missingFact.authoritative()).isFalse();
        assertThat(missingFact.marginFloorProven()).isFalse();

        Bc04ObserveOnlyHandoffFact nullFact = marginGovernance.toObserveOnlyBc04Facts(
                null, MarginSource.COST_BASIS, List.of());
        assertThat(nullFact.authoritative()).isFalse();
        assertThat(nullFact.marginFloorProven()).isFalse();

        Bc04ObserveOnlyHandoffFact emptyLinesFact = marginGovernance.toObserveOnlyBc04Facts(
                MarginAssessment.builder().source(MarginSource.COST_BASIS.wireValue()).lines(List.of()).build(),
                MarginSource.COST_BASIS, List.of());
        assertThat(emptyLinesFact.authoritative()).isFalse();
        assertThat(emptyLinesFact.marginFloorProven()).isFalse();

        // Complete cost-basis evidence with no missing cost returns authoritative=true for Admin
        MarginAssessment complete = MarginAssessment.builder()
                .source(MarginSource.COST_BASIS.wireValue())
                .quoteMarginFraction(new BigDecimal("0.4000"))
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0).productExternalId("SKU-CORE")
                        .marginFraction(new BigDecimal("0.4000")).build()))
                .build();
        Bc04ObserveOnlyHandoffFact completeFact = marginGovernance.toObserveOnlyBc04Facts(
                complete, MarginSource.COST_BASIS, List.of());
        assertThat(completeFact.authoritative()).isTrue();
        assertThat(completeFact.marginFloorProven()).isTrue();
    }

    @Test
    @DisplayName("B3: PricingAuditViews strips marginFloor/guidance keys, drops cost-key diffs, filters financialMetrics, and sanitizes top-level explanationCodes")
    void pricingAuditViewsClosesAllCostKeyAndReplayDiffLeaksForNonAdmin() throws Exception {
        var exactReader = CalculationTraceCodec.exactTreeReader(MAPPER);

        CalculationReplayResult costAndGuidanceDiffs = new CalculationReplayResult(
                80L, "u-80", CalculationReplayResult.Outcome.MISMATCH, null, "pb:1", "rs:1", "rs:1", 6,
                List.of(
                        new CalculationReplayResult.ElementDifference("marginFloor",
                                exactReader.readTree("{\"floorApplies\":true}"),
                                exactReader.readTree("{\"floorApplies\":false}")),
                        new CalculationReplayResult.ElementDifference("unitCost",
                                exactReader.readTree("55.00"), exactReader.readTree("60.00")),
                        new CalculationReplayResult.ElementDifference("floorPrice",
                                exactReader.readTree("73.34"), exactReader.readTree("80.00")),
                        new CalculationReplayResult.ElementDifference("marginSource",
                                exactReader.readTree("\"placeholder\""), exactReader.readTree("\"cost-basis\"")),
                        new CalculationReplayResult.ElementDifference("financialMetrics",
                                exactReader.readTree("{\"tcv\":800.00,\"marginFraction\":0.3125,\"unclassifiedCostMetric\":55.00}"),
                                exactReader.readTree("{\"tcv\":800.00,\"marginFraction\":0.2500,\"unclassifiedCostMetric\":60.00}")),
                        new CalculationReplayResult.ElementDifference("explanationCodes",
                                exactReader.readTree("[\"COST_CURRENCY_MISMATCH: SKU-CORE (cost EUR, price USD)\"]"),
                                exactReader.readTree("[\"MARGIN_BELOW_FLOOR\"]")),
                        new CalculationReplayResult.ElementDifference("lineResults[0]",
                                exactReader.readTree("{\"finalPrice\":800.00,\"metadata\":{\"marginFloor\":{\"floorApplies\":false},\"ceilingPrice\":120.00,\"floorPct\":0.25,\"targetPct\":0.35,\"ceilingPct\":0.50}}"),
                                exactReader.readTree("{\"finalPrice\":800.00,\"metadata\":{\"marginFloor\":{\"floorApplies\":true},\"ceilingPrice\":130.00,\"floorPct\":0.30,\"targetPct\":0.40,\"ceilingPct\":0.55}}"))));

        TestCallers.signInUser("sales-rep", "CPQ.User");
        CalculationReplayResult redacted = PricingAuditViews.redactReplayResultForCaller(costAndGuidanceDiffs);
        assertThat(redacted.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(redacted.differences()).isEmpty();

        // When a commercial code also changes in explanationCodes, raw cost codes are still sanitized (never leaked)
        CalculationReplayResult mixedExplanationDiff = new CalculationReplayResult(
                81L, "u-81", CalculationReplayResult.Outcome.MISMATCH, null, "pb:1", "rs:1", "rs:1", 2,
                List.of(
                        new CalculationReplayResult.ElementDifference("explanationCodes",
                                exactReader.readTree("[\"COST_CURRENCY_MISMATCH: SKU (cost EUR, price USD)\",\"VOLUME_DISCOUNT\"]"),
                                exactReader.readTree("[\"MARGIN_BELOW_FLOOR\"]")),
                        new CalculationReplayResult.ElementDifference("financialMetrics",
                                exactReader.readTree("{\"tcv\":800.00,\"unclassifiedSecret\":55.00}"),
                                exactReader.readTree("{\"tcv\":900.00,\"unclassifiedSecret\":60.00}"))));
        CalculationReplayResult redactedMixed = PricingAuditViews.redactReplayResultForCaller(mixedExplanationDiff);
        assertThat(redactedMixed.outcome()).isEqualTo(CalculationReplayResult.Outcome.MISMATCH);
        assertThat(redactedMixed.differences()).hasSize(2);
        String mixedJson = MAPPER.writeValueAsString(redactedMixed);
        assertThat(mixedJson).contains("POLICY_REVIEW_REQUIRED", "VOLUME_DISCOUNT", "800.00", "900.00")
                .doesNotContain("COST_CURRENCY_MISMATCH", "EUR", "MARGIN_BELOW_FLOOR", "unclassifiedSecret", "55.00");
    }

    @Test
    @DisplayName("B4: non-Admin callers see zero floor-oracle, source-label, or placeholder-cost leaks while keeping commercial hard limits")
    void nonAdminCannotBinarySearchMarginFloorOrObserveCostSourceMetadata() {
        TestCallers.signInUser("sales-rep", "CPQ.User");

        // $73.33 (below 25% margin floor) vs $73.34 (clears 25% margin floor), both within non-cost commercial limits ($70-$150, <=35% disc)
        ObserveOnlyMarginFact at7333Sales = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("80.00"),
                        new BigDecimal("73.33"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.COST_BASIS, SERVER_LIMITS_25_FLOOR);
        ObserveOnlyMarginFact at7334Sales = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("80.00"),
                        new BigDecimal("73.34"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.COST_BASIS, SERVER_LIMITS_25_FLOOR);

        for (ObserveOnlyMarginFact fact : List.of(at7333Sales, at7334Sales)) {
            assertThat(fact.costRedacted()).isTrue();
            assertThat(fact.marginSource()).isNull();
            assertThat(fact.marginSourceLabel()).isNull();
            assertThat(fact.authoritative()).isFalse();
            assertThat(fact.marginPct()).isNull();
            assertThat(fact.guidanceOutcome()).isNull();
            assertThat(fact.marginFloorOutcome()).isNull();
            assertThat(fact.hardLimitOutcome().anyBreached()).isFalse();
            assertThat(fact.hardLimitOutcome().absoluteMarginFloorBreached()).isFalse();
            assertThat(fact.bc04ReviewSignaled()).isFalse();
            assertThat(fact.bc04FactSignals()).isEmpty();
        }

        // Non-cost commercial hard limits ($60 < $70 price floor, 40% > 35% discount) STILL surface cleanly for non-Admin
        ObserveOnlyMarginFact commercialBreach = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput("P2", new BigDecimal("100.00"), new BigDecimal("100.00"),
                        new BigDecimal("60.00"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                MarginSource.PLACEHOLDER, SERVER_LIMITS_25_FLOOR);
        assertThat(commercialBreach.marginSource()).isNull();
        assertThat(commercialBreach.marginSourceLabel()).isNull();
        assertThat(commercialBreach.marginFloorOutcome()).isNull();
        assertThat(commercialBreach.hardLimitOutcome().anyBreached()).isTrue();
        assertThat(commercialBreach.hardLimitOutcome().absolutePriceFloorBreached()).isTrue();
        assertThat(commercialBreach.hardLimitOutcome().maxTotalDiscountBreached()).isTrue();
        assertThat(commercialBreach.hardLimitOutcome().breachedLimitCodes())
                .containsExactlyInAnyOrder(
                        "ABSOLUTE_PRICE_FLOOR_BREACHED",
                        "MAX_TOTAL_DISCOUNT_BREACHED",
                        "MAX_DISCRETIONARY_DISCOUNT_BREACHED");

        // Multi-period under non-Admin masks marginSource and margin-only floor failures while surfacing commercial hard-limit period P2
        MultiPeriodObserveOnlyAssessment multiSales = evaluator.buildObserveOnlyMultiPeriodFact(
                List.of(
                        new PeriodEvaluationInput("P1", new BigDecimal("100.00"), new BigDecimal("80.00"),
                                new BigDecimal("73.33"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10),
                        new PeriodEvaluationInput("P2", new BigDecimal("100.00"), new BigDecimal("100.00"),
                                new BigDecimal("60.00"), new BigDecimal("55.00"), GUIDANCE_30_40_55, null, null, 10)),
                MarginSource.COST_BASIS, SERVER_LIMITS_25_FLOOR);
        assertThat(multiSales.marginSource()).isNull();
        assertThat(multiSales.anyPeriodGuidanceBreached()).isFalse();
        assertThat(multiSales.anyPeriodFloorUnprovenOrBreached()).isFalse();
        assertThat(multiSales.anyPeriodHardLimitBreached()).isTrue();
        assertThat(multiSales.failingPeriodIds()).containsExactly("P2");

        // MarginGovernance masks marginSource, placeholderFallback, marginFloorProven, canRouteMarginApproval, belowFloor for non-Admin
        MarginAssessment assessment = MarginAssessment.builder()
                .source(MarginSource.COST_BASIS.wireValue())
                .quoteMarginFraction(new BigDecimal("0.2361"))
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0).productExternalId("SKU-CORE")
                        .marginFraction(new BigDecimal("0.2361")).build()))
                .build();
        Bc04ObserveOnlyHandoffFact salesHandoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment, MarginSource.COST_BASIS, List.of("MARGIN_BELOW_FLOOR"));
        assertThat(salesHandoff.costRedacted()).isTrue();
        assertThat(salesHandoff.marginSource()).isNull();
        assertThat(salesHandoff.authoritative()).isFalse();
        assertThat(salesHandoff.placeholderFallback()).isFalse();
        assertThat(salesHandoff.marginFloorProven()).isFalse();
        assertThat(salesHandoff.canRouteMarginApproval()).isFalse();
        assertThat(salesHandoff.quoteMarginFraction()).isNull();
        assertThat(salesHandoff.lines().get(0).belowFloor()).isFalse();
        assertThat(salesHandoff.lines().get(0).marginFraction()).isNull();
    }
}
