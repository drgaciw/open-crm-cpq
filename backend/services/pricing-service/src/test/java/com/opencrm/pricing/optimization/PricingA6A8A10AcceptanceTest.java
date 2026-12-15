package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.CalculationReplayService;
import com.opencrm.pricing.execution.CalculationReplayService.ModeReplayResult;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayMode;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingAuditViews;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.WaterfallExplainService;
import com.opencrm.pricing.execution.WaterfallExplainService.DisambiguatedLineWaterfall;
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
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryComparisonResult;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryRankingProvider;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryStatus;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryTimeoutException;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AlternativeOffer;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.DeterministicQuoteSnapshot;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.ProviderRankingOutput;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.SeparateRevisionComparison;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.DiscountBreakdown;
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
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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

/**
 * Shared Loop 6 acceptance suite (L6-R05) closing DRG-1023 and DRG-440 across A6.1, A6.2, A8, A10, and T23.
 */
@Tag("unit")
@DisplayName("DRG-1023 & DRG-440 (L6-R05) A6/A8/A10 margin, advisory comparison, and 3-mode replay")
class PricingA6A8A10AcceptanceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);
    private static final Instant GUARANTEE_ENDS = Instant.parse("2026-07-15T23:59:59Z");
    private static final Guidance FLOOR_25_TARGET_35_CEILING_50 =
            new Guidance(new BigDecimal("0.25"), new BigDecimal("0.35"), new BigDecimal("0.50"), "BAND-STD-25-35-50");

    private final CommercialDiscountAndFloorEvaluator evaluator = new CommercialDiscountAndFloorEvaluator();
    private final MarginGovernance marginGovernance = new MarginGovernance();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A8: $100 list / $80 eligible base / $72 net separates 28% total erosion and 10% discretionary")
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
    @DisplayName("A8/A6.2: $55 cost / 25% min floor strictly fails $73.33 and clears $73.34")
    void exactAlgebraicFloorFails7333AndClears7334() {
        ObserveOnlyMarginFact at7333 = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput(
                        "P1",
                        new BigDecimal("100.00"),
                        new BigDecimal("80.00"),
                        new BigDecimal("73.33"),
                        new BigDecimal("55.00"),
                        FLOOR_25_TARGET_35_CEILING_50,
                        null,
                        null,
                        10),
                MarginSource.COST_BASIS);

        ObserveOnlyMarginFact at7334 = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput(
                        "P1",
                        new BigDecimal("100.00"),
                        new BigDecimal("80.00"),
                        new BigDecimal("73.34"),
                        new BigDecimal("55.00"),
                        FLOOR_25_TARGET_35_CEILING_50,
                        null,
                        null,
                        10),
                MarginSource.COST_BASIS);

        assertThat(at7333.bandPosition()).isEqualTo(BandPosition.BELOW_FLOOR);
        assertThat(at7333.floorCleared()).isFalse();
        assertThat(at7333.requiresApproval()).isTrue();
        assertThat(at7333.requiredApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(at7333.observeOnly()).isTrue();
        assertThat(at7333.authorizesPrice()).isFalse();

        assertThat(at7334.bandPosition()).isEqualTo(BandPosition.BELOW_TARGET);
        assertThat(at7334.floorCleared()).isTrue();
        assertThat(at7334.requiresApproval()).isFalse();
        assertThat(at7334.requiredApprovalTier()).isNull();
    }

    @Test
    @DisplayName("A6.2: observe-only BC-04 handoff explicitly labels placeholder as non-authoritative and cost-basis as authoritative")
    void observeOnlyFactsLabelPlaceholderNonAuthoritativeForBc04() {
        ObserveOnlyMarginFact placeholderFact = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput(
                        "P1",
                        new BigDecimal("100.00"),
                        new BigDecimal("80.00"),
                        new BigDecimal("72.00"),
                        new BigDecimal("55.00"),
                        FLOOR_25_TARGET_35_CEILING_50,
                        null,
                        null,
                        1),
                MarginSource.PLACEHOLDER);

        assertThat(placeholderFact.marginSource()).isEqualTo(MarginSource.PLACEHOLDER);
        assertThat(placeholderFact.marginSourceLabel()).isEqualTo("placeholder-non-authoritative");
        assertThat(placeholderFact.authoritative()).isFalse();
        assertThat(placeholderFact.observeOnly()).isTrue();
        assertThat(placeholderFact.authorizesPrice()).isFalse();

        MarginAssessment assessment = MarginAssessment.builder()
                .source(MarginSource.PLACEHOLDER.wireValue())
                .quoteMarginFraction(new BigDecimal("0.4000"))
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0)
                        .productExternalId("SKU-CORE")
                        .marginFraction(new BigDecimal("0.4000"))
                        .build()))
                .build();

        Bc04ObserveOnlyHandoffFact placeholderHandoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment, MarginSource.PLACEHOLDER, List.of("MARGIN_BELOW_FLOOR"), "DEAL_DESK");
        assertThat(placeholderHandoff.marginSource()).isEqualTo("placeholder-non-authoritative");
        assertThat(placeholderHandoff.authoritative()).isFalse();
        assertThat(placeholderHandoff.observeOnly()).isTrue();
        assertThat(placeholderHandoff.placeholderFallback()).isTrue();

        Bc04ObserveOnlyHandoffFact costBasisHandoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment, MarginSource.COST_BASIS, List.of("MARGIN_BELOW_FLOOR"), "DEAL_DESK");
        assertThat(costBasisHandoff.marginSource()).isEqualTo("cost-basis");
        assertThat(costBasisHandoff.authoritative()).isTrue();
        assertThat(costBasisHandoff.placeholderFallback()).isFalse();
        assertThat(costBasisHandoff.approvalTier()).isEqualTo("DEAL_DESK");
        assertThat(costBasisHandoff.approvalReasons()).containsExactly("MARGIN_BELOW_FLOOR");
    }

    @Test
    @DisplayName("A6.1/A6.2: advisory ranks ONLY eligible current alternatives and NEVER authorizes $72 or clears DEAL_DESK approval")
    void ranksOnlyEligibleCurrentAlternativesAndNeverAuthorizes72() {
        PriceAdvisoryComparisonService service = new PriceAdvisoryComparisonService(evaluator, false);
        assertThat(service.isJevAdvisoryEnabled()).isFalse();

        DeterministicQuoteSnapshot snapshot = belowFloor72Snapshot();
        List<AlternativeOffer> candidates = List.of(
                offer("OFFER-ELIGIBLE-72", "SKU-CORE", "USD", "72.00", "0.92", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)),
                offer("OFFER-ELIGIBLE-78", "SKU-CORE", "USD", "78.00", "0.84", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)),
                offer("OFFER-INELIGIBLE", "SKU-CORE", "USD", "75.00", "0.99", false, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)),
                offer("OFFER-EXPIRED", "SKU-CORE", "USD", "74.00", "0.98", true, true, false,
                        AS_OF.minusDays(30), AS_OF.minusDays(1)),
                offer("OFFER-RETIRED", "SKU-CORE", "USD", "76.00", "0.97", true, true, true,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)),
                offer("OFFER-NOT-CURRENT", "SKU-CORE", "USD", "76.00", "0.96", true, false, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)),
                offer("OFFER-WRONG-CCY", "SKU-CORE", "EUR", "76.00", "0.95", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)));

        // ADR-015 default disabled with no offline fixture returns DISABLED_BY_POLICY & 0 external calls.
        AdvisoryComparisonResult disabled = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS, null);
        assertThat(disabled.status()).isEqualTo(AdvisoryStatus.DISABLED_BY_POLICY);
        assertThat(disabled.externalModelCallsMade()).isFalse();
        assertThat(disabled.rankedAlternatives()).isEmpty();
        assertThat(disabled.preservedCalculatedNetUnitPrice()).isEqualByComparingTo("72.00");
        assertThat(disabled.preservedApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(disabled.preservedApprovalReasons()).containsExactly("MARGIN_BELOW_FLOOR");
        assertThat(disabled.preservedPriceGuaranteeEndsAt()).isEqualTo(GUARANTEE_ENDS);

        // With offline deterministic fixture: ineligible/expired/retired/wrong-currency excluded BEFORE ranking.
        AdvisoryComparisonResult ranked = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS,
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider());

        assertThat(ranked.status()).isEqualTo(AdvisoryStatus.RANKED);
        assertThat(ranked.externalModelCallsMade()).isFalse();
        assertThat(ranked.rankedAlternatives()).extracting(a -> a.offerId())
                .containsExactly("OFFER-ELIGIBLE-72", "OFFER-ELIGIBLE-78");
        assertThat(ranked.excludedOfferIds()).containsExactlyInAnyOrder(
                "OFFER-INELIGIBLE", "OFFER-EXPIRED", "OFFER-RETIRED", "OFFER-NOT-CURRENT", "OFFER-WRONG-CCY");
        // Even though top suggestion is $72.00, it NEVER authorizes $72 or clears MARGIN_BELOW_FLOOR / DEAL_DESK!
        assertThat(ranked.authorizesQuotedPrice()).isFalse();
        assertThat(ranked.clearsApprovalRequirement()).isFalse();
        assertThat(ranked.preservesDeterministicPricing()).isTrue();
        assertThat(ranked.preservedCalculatedNetUnitPrice()).isEqualByComparingTo("72.00");
        assertThat(ranked.preservedApprovalState()).isEqualTo("PENDING");
        assertThat(ranked.preservedApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(ranked.preservedApprovalReasons()).containsExactly("MARGIN_BELOW_FLOOR");
        assertThat(ranked.preservedPriceGuaranteeEndsAt()).isEqualTo(GUARANTEE_ENDS);
        assertThat(ranked.rankedAlternatives()).allSatisfy(alt -> {
            assertThat(alt.advisoryOnly()).isTrue();
            assertThat(alt.authorizesPrice()).isFalse();
            assertThat(alt.clearsFloorBreach()).isFalse();
            assertThat(alt.clearsApprovalRequirement()).isFalse();
        });
    }

    @Test
    @DisplayName("A6.1: timeout, provider failure, and stale replay preserve exact price, approvals, and price guarantee")
    void timeoutFailureAndStaleReplayPreserveDeterministicPriceApprovalsAndGuarantee() {
        PriceAdvisoryComparisonService service = new PriceAdvisoryComparisonService(evaluator, false);
        DeterministicQuoteSnapshot snapshot = belowFloor72Snapshot();
        List<AlternativeOffer> candidates = List.of(
                offer("OFFER-ELIGIBLE-78", "SKU-CORE", "USD", "78.00", "0.84", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)));

        AdvisoryRankingProvider timeoutProvider = (s, c, d) -> {
            throw new AdvisoryTimeoutException("Offline fixture timeout after 1500ms");
        };
        AdvisoryComparisonResult timedOut = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS, timeoutProvider);
        assertThat(timedOut.status()).isEqualTo(AdvisoryStatus.ADVISORY_TIMEOUT);
        assertPreserved(timedOut, snapshot);

        AdvisoryRankingProvider failingProvider = (s, c, d) -> {
            throw new IllegalStateException("Fixture unavailable");
        };
        AdvisoryComparisonResult failed = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS, failingProvider);
        assertThat(failed.status()).isEqualTo(AdvisoryStatus.ADVISORY_UNAVAILABLE);
        assertPreserved(failed, snapshot);

        AdvisoryRankingProvider staleRevProvider = (s, c, d) -> new ProviderRankingOutput(
                "offline-fixture-v1", s.quoteRevision() - 1, s.commercialDigest(), c);
        AdvisoryComparisonResult staleRev = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS, staleRevProvider);
        assertThat(staleRev.status()).isEqualTo(AdvisoryStatus.STALE_ADVISORY_REPLAY);
        assertPreserved(staleRev, snapshot);

        AdvisoryRankingProvider staleDigestProvider = (s, c, d) -> new ProviderRankingOutput(
                "offline-fixture-v1", s.quoteRevision(), "sha256:stale-digest", c);
        AdvisoryComparisonResult staleDigest = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS, staleDigestProvider);
        assertThat(staleDigest.status()).isEqualTo(AdvisoryStatus.STALE_ADVISORY_REPLAY);
        assertPreserved(staleDigest, snapshot);
    }

    @Test
    @DisplayName("A6.1/A6.2: role-filtered cost redaction hides cost/margin from non-Admin callers and preserves for Admin")
    void roleFilteredCostRedactionHidesCostFromNonAdminCallers() {
        PriceAdvisoryComparisonService service = new PriceAdvisoryComparisonService(evaluator, false);
        DeterministicQuoteSnapshot snapshot = belowFloor72Snapshot();
        List<AlternativeOffer> candidates = List.of(
                offer("OFFER-ELIGIBLE-78", "SKU-CORE", "USD", "78.00", "0.84", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)));

        AdvisoryComparisonResult raw = service.compare(
                snapshot, candidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS,
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider());

        // Non-Admin (CPQ.User) gets redacted cost & margin fields across advisory result and BC-04 handoff.
        TestCallers.signInUser("rep-1", "CPQ.User");
        AdvisoryComparisonResult repView = service.redactForCurrentCaller(raw);
        assertThat(repView.costRedacted()).isTrue();
        assertThat(repView.observeOnlyMarginFact().costRedacted()).isTrue();
        assertThat(repView.observeOnlyMarginFact().marginPct()).isNull();
        assertThat(repView.observeOnlyMarginFact().bandPosition()).isNull();
        assertThat(repView.observeOnlyMarginFact().discountBreakdown().totalReductionFromListPct())
                .isEqualByComparingTo("0.2800");
        assertThat(repView.rankedAlternatives()).allSatisfy(alt -> {
            assertThat(alt.unitCost()).isNull();
            assertThat(alt.floorPrice()).isNull();
            assertThat(alt.marginFraction()).isNull();
            assertThat(alt.suggestedUnitPrice()).isEqualByComparingTo("78.00");
        });

        // Admin retains full cost & margin visibility.
        TestCallers.signInUser("admin-1", "Admin");
        AdvisoryComparisonResult adminView = service.redactForCurrentCaller(raw);
        assertThat(adminView.costRedacted()).isFalse();
        assertThat(adminView.observeOnlyMarginFact().marginPct()).isNotNull();
        assertThat(adminView.rankedAlternatives().get(0).unitCost()).isEqualByComparingTo("55.00");
        assertThat(adminView.rankedAlternatives().get(0).floorPrice()).isEqualByComparingTo("73.34");

        // BC-04 observe-only handoff cost redaction also hides marginFraction & missingCostReason for non-Admin.
        MarginAssessment assessment = MarginAssessment.builder()
                .source(MarginSource.COST_BASIS.wireValue())
                .quoteMarginFraction(new BigDecimal("0.2361"))
                .lines(List.of(LineMargin.builder()
                        .lineIndex(0)
                        .productExternalId("SKU-CORE")
                        .marginFraction(new BigDecimal("0.2361"))
                        .unitCost(CostEvidence.builder().unitCost(new BigDecimal("55.00")).currency("USD").build())
                        .build()))
                .build();
        Bc04ObserveOnlyHandoffFact handoff = marginGovernance.toObserveOnlyBc04Facts(
                assessment, MarginSource.COST_BASIS, List.of("MARGIN_BELOW_FLOOR"), "DEAL_DESK");
        Bc04ObserveOnlyHandoffFact redactedHandoff = marginGovernance.redactCostForRole(handoff, false);
        assertThat(redactedHandoff.costRedacted()).isTrue();
        assertThat(redactedHandoff.quoteMarginFraction()).isNull();
        assertThat(redactedHandoff.lines().get(0).marginFraction()).isNull();
        assertThat(redactedHandoff.approvalTier()).isEqualTo("DEAL_DESK");
        assertThat(redactedHandoff.approvalReasons()).containsExactly("MARGIN_BELOW_FLOOR");
    }

    @Test
    @DisplayName("A6.1: running a new comparison allocates a separate revision without mutating base quote state")
    void separateRevisionForNewComparisonDoesNotMutateBaseRevision() {
        PriceAdvisoryComparisonService service = new PriceAdvisoryComparisonService(evaluator, false);
        DeterministicQuoteSnapshot base = belowFloor72Snapshot();
        List<AlternativeOffer> newCandidates = List.of(
                offer("OFFER-ALT-82", "SKU-CORE", "USD", "82.00", "0.79", true, true, false,
                        AS_OF.minusDays(5), AS_OF.plusDays(30)));

        SeparateRevisionComparison separate = service.compareOnSeparateRevision(
                base, newCandidates, AS_OF, FLOOR_25_TARGET_35_CEILING_50, MarginSource.COST_BASIS,
                PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider());

        assertThat(separate.baseRevisionNumber()).isEqualTo(3);
        assertThat(separate.comparisonRevisionNumber()).isEqualTo(4);
        assertThat(separate.mutatedBaseRevision()).isFalse();
        assertThat(separate.untouchedBaseSnapshot()).isEqualTo(base);
        assertThat(separate.untouchedBaseSnapshot().quoteRevision()).isEqualTo(3);
        assertThat(separate.untouchedBaseSnapshot().calculatedNetUnitPrice()).isEqualByComparingTo("72.00");
        assertThat(separate.untouchedBaseSnapshot().priceGuaranteeEndsAt()).isEqualTo(GUARANTEE_ENDS);
        assertThat(separate.comparisonRevisionResult().quoteRevision()).isEqualTo(4);
        assertThat(separate.comparisonRevisionResult().status()).isEqualTo(AdvisoryStatus.RANKED);
    }

    @Test
    @DisplayName("A10/T23: 3 replay modes (STORED_EVIDENCE, PINNED_VERSION_REEVALUATION, CURRENT_CATALOG_COMPARISON) + identical-SKU disambiguation + cost redaction")
    void threeReplayModesWithIdenticalSkuDisambiguationAndCostRedaction() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);
        WaterfallExplainService explainService = new WaterfallExplainService(auditRepo, MAPPER);

        // Two lines sharing the EXACT same SKU ("SKU-CORE") with different discriminators, quantities, and unit prices.
        PricingLineResult recordedLine0 = PricingLineResult.builder()
                .productExternalId("SKU-CORE")
                .quantity(10)
                .listPrice(new BigDecimal("100.00"))
                .unitPrice(new BigDecimal("80.00"))
                .finalPrice(new BigDecimal("800.00"))
                .metadata(Map.of(
                        "lineId", "line-seat-primary",
                        "unitCost", new BigDecimal("55.00"),
                        "marginFraction", new BigDecimal("0.3125")))
                .build();
        PricingLineResult recordedLine1 = PricingLineResult.builder()
                .productExternalId("SKU-CORE")
                .quantity(5)
                .listPrice(new BigDecimal("100.00"))
                .unitPrice(new BigDecimal("72.00"))
                .finalPrice(new BigDecimal("360.00"))
                .metadata(Map.of(
                        "lineId", "line-seat-expansion",
                        "unitCost", new BigDecimal("55.00"),
                        "marginFraction", new BigDecimal("0.2361"),
                        "marginGovernance", Map.of("approvalTier", "DEAL_DESK", "marginFraction", new BigDecimal("0.2361"))))
                .build();
        PricingResult recordedResult = PricingResult.builder()
                .success(true)
                .approvalState("PENDING")
                .approvalTier("DEAL_DESK")
                .explanationCodes(List.of("MARGIN_BELOW_FLOOR"))
                .financialMetrics(FinancialMetrics.builder()
                        .tcv(new BigDecimal("1160.00"))
                        .marginFraction(new BigDecimal("0.2888"))
                        .estimatedMarginPct(new BigDecimal("28.88"))
                        .build())
                .lineResults(List.of(recordedLine0, recordedLine1))
                .waterfall(PricingWaterfall.builder()
                        .steps(List.of(
                                PricingWaterfallStep.builder()
                                        .stepType(WaterfallStepType.LIST_PRICE)
                                        .lineIndex(0)
                                        .productExternalId("SKU-CORE")
                                        .amount(new BigDecimal("1000.00"))
                                        .runningTotal(new BigDecimal("1000.00"))
                                        .build(),
                                PricingWaterfallStep.builder()
                                        .stepType(WaterfallStepType.NET_PRICE)
                                        .lineIndex(0)
                                        .productExternalId("SKU-CORE")
                                        .amount(new BigDecimal("800.00"))
                                        .runningTotal(new BigDecimal("800.00"))
                                        .build(),
                                PricingWaterfallStep.builder()
                                        .stepType(WaterfallStepType.LIST_PRICE)
                                        .lineIndex(1)
                                        .productExternalId("SKU-CORE")
                                        .amount(new BigDecimal("500.00"))
                                        .runningTotal(new BigDecimal("500.00"))
                                        .build(),
                                PricingWaterfallStep.builder()
                                        .stepType(WaterfallStepType.NET_PRICE)
                                        .lineIndex(1)
                                        .productExternalId("SKU-CORE")
                                        .amount(new BigDecimal("360.00"))
                                        .runningTotal(new BigDecimal("360.00"))
                                        .build()))
                        .build())
                .build();

        PricingContext context = PricingContext.builder()
                .customerExternalId("CUST-1")
                .quoteExternalId("Q-T23")
                .currency("USD")
                .region("NA")
                .durationInMonths(12)
                .lineItems(List.of(
                        PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(10)
                                .metadata(Map.of("lineId", "line-seat-primary")).build(),
                        PricingLineRequest.builder().productExternalId("SKU-CORE").quantity(5)
                                .metadata(Map.of("lineId", "line-seat-expansion")).build()))
                .build();

        CalculationTrace trace = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION,
                "c".repeat(64),
                "pricebook:pb-1:v1",
                "ruleset:1:v1",
                Instant.parse("2026-06-01T10:00:00Z"),
                "Z",
                context,
                null,
                Map.of(),
                recordedResult);
        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        PricingAuditLog audit = PricingAuditLog.builder()
                .id(42L)
                .uuid("audit-42")
                .quoteExternalId("Q-T23")
                .customerExternalId("CUST-1")
                .inputSnapshot(MAPPER.writeValueAsString(context))
                .outputSnapshot(MAPPER.writeValueAsString(recordedResult))
                .waterfallTrace(MAPPER.writeValueAsString(recordedResult.getWaterfall()))
                .executedAt(Instant.parse("2026-06-01T10:00:00Z"))
                .configHash(trace.configHash())
                .priceBookVersion(trace.priceBookVersion())
                .procedureVersion(trace.procedureVersion())
                .calculationTrace(encoded.bytes())
                .traceEncoding(encoded.encoding())
                .traceStatus(TraceStatus.CAPTURED)
                .traceUncompressedBytes(encoded.uncompressedBytes())
                .traceSha256(encoded.sha256())
                .build();
        when(auditRepo.findById(42L)).thenReturn(Optional.of(audit));

        // 1) Mode 1: STORED_EVIDENCE -> ZERO execution service calls, SHA-256 verified, disambiguated identical-SKU keys.
        ModeReplayResult stored = replayService.replay(42L, ReplayMode.STORED_EVIDENCE, false);
        assertThat(stored.mode()).isEqualTo(ReplayMode.STORED_EVIDENCE);
        assertThat(stored.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(stored.sha256Verified()).isTrue();
        assertThat(stored.mutatedRecordedAudit()).isFalse();
        assertThat(stored.disambiguatedLineKeys()).containsExactly(
                "0:SKU-CORE#line-seat-primary",
                "1:SKU-CORE#line-seat-expansion");
        verify(executionService, never()).replay(any());
        verify(executionService, never()).simulate(any());

        // 2) Mode 2: PINNED_VERSION_REEVALUATION -> calls pricingExecutionService.replay(trace), exact MATCH.
        when(executionService.replay(any(CalculationTrace.class)))
                .thenReturn(new PricingExecutionService.ReplayedCalculation(recordedResult, "ruleset:1:v1"));
        ModeReplayResult pinned = replayService.replay(42L, ReplayMode.PINNED_VERSION_REEVALUATION, false);
        assertThat(pinned.mode()).isEqualTo(ReplayMode.PINNED_VERSION_REEVALUATION);
        assertThat(pinned.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(pinned.differences()).isEmpty();
        assertThat(pinned.disambiguatedLineKeys()).containsExactly(
                "0:SKU-CORE#line-seat-primary",
                "1:SKU-CORE#line-seat-expansion");
        verify(executionService, times(1)).replay(any(CalculationTrace.class));

        // 3) Mode 3: CURRENT_CATALOG_COMPARISON -> simulates against updated catalog (line 1 price rises to $90),
        // allocates separate comparisonRevisionId, does NOT mutate recorded audit, disambiguates identical-SKU lines,
        // and redacts cost/margin keys for non-Admin caller!
        PricingLineResult currentLine1 = PricingLineResult.builder()
                .productExternalId("SKU-CORE")
                .quantity(5)
                .listPrice(new BigDecimal("110.00"))
                .unitPrice(new BigDecimal("90.00"))
                .finalPrice(new BigDecimal("450.00"))
                .metadata(Map.of(
                        "lineId", "line-seat-expansion",
                        "unitCost", new BigDecimal("55.00"),
                        "marginFraction", new BigDecimal("0.3889")))
                .build();
        PricingResult currentCatalogResult = PricingResult.builder()
                .success(true)
                .approvalState("APPROVED")
                .financialMetrics(FinancialMetrics.builder()
                        .tcv(new BigDecimal("1250.00"))
                        .marginFraction(new BigDecimal("0.3400"))
                        .estimatedMarginPct(new BigDecimal("34.00"))
                        .build())
                .lineResults(List.of(recordedLine0, currentLine1))
                .waterfall(recordedResult.getWaterfall())
                .build();
        when(executionService.simulate(any(PricingContext.class))).thenReturn(currentCatalogResult);

        TestCallers.signInUser("rep-2", "CPQ.User");
        ModeReplayResult currentRep = replayService.replay(42L, ReplayMode.CURRENT_CATALOG_COMPARISON);
        assertThat(currentRep.mode()).isEqualTo(ReplayMode.CURRENT_CATALOG_COMPARISON);
        assertThat(currentRep.outcome()).isEqualTo(CalculationReplayResult.Outcome.MISMATCH);
        assertThat(currentRep.comparisonRevisionId()).startsWith("cmp-42-");
        assertThat(currentRep.mutatedRecordedAudit()).isFalse();
        assertThat(currentRep.costRedacted()).isTrue();
        // Only the second identical-SKU line ("1:SKU-CORE#line-seat-expansion") differs; first line stays matched!
        assertThat(currentRep.disambiguatedLineDifferences()).hasSize(1);
        var lineDiff = currentRep.disambiguatedLineDifferences().get(0);
        assertThat(lineDiff.lineIndex()).isEqualTo(1);
        assertThat(lineDiff.lineKey()).isEqualTo("1:SKU-CORE#line-seat-expansion");
        assertThat(lineDiff.productExternalId()).isEqualTo("SKU-CORE");
        assertThat(lineDiff.lineDiscriminator()).isEqualTo("line-seat-expansion");
        assertThat(lineDiff.recorded().get("finalPrice").decimalValue()).isEqualByComparingTo("360.00");
        assertThat(lineDiff.replayed().get("finalPrice").decimalValue()).isEqualByComparingTo("450.00");
        // Non-Admin cost redaction scrubbed unitCost, marginFraction, marginGovernance, estimatedMarginPct from diffs!
        String repDiffJson = MAPPER.writeValueAsString(currentRep.disambiguatedLineDifferences())
                + MAPPER.writeValueAsString(currentRep.differences());
        assertThat(repDiffJson).doesNotContain("unitCost", "marginFraction", "marginGovernance", "estimatedMarginPct");

        // Admin retains cost fields in replay diffs.
        TestCallers.signInUser("admin-2", "Admin");
        ModeReplayResult currentAdmin = replayService.replay(42L, ReplayMode.CURRENT_CATALOG_COMPARISON);
        assertThat(currentAdmin.costRedacted()).isFalse();
        JsonNode adminLineDiffRecorded = currentAdmin.disambiguatedLineDifferences().get(0).recorded();
        assertThat(adminLineDiffRecorded.get("metadata").get("unitCost").decimalValue()).isEqualByComparingTo("55.00");

        // WaterfallExplainService disambiguates identical-SKU lines cleanly without key collisions.
        List<DisambiguatedLineWaterfall> explained = explainService.explainLinesDisambiguated("Q-T23", 42L);
        assertThat(explained).hasSize(2);
        assertThat(explained).extracting(DisambiguatedLineWaterfall::lineKey)
                .containsExactly("0:SKU-CORE#line-seat-primary", "1:SKU-CORE#line-seat-expansion");
        assertThat(explained.get(0).waterfall().getSteps()).hasSize(2);
        assertThat(explained.get(1).waterfall().getSteps()).hasSize(2);
        verify(auditRepo, never()).save(any());
    }

    @Test
    @DisplayName("A10: STORED_EVIDENCE detects tampered trace SHA-256 and handles OVERFLOW fallback without execution")
    void storedEvidenceDetectsTamperedShaAndSupportsOverflowFallback() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);

        PricingResult result = PricingResult.builder()
                .success(true)
                .lineResults(List.of(
                        PricingLineResult.builder().productExternalId("SKU-DUP").quantity(1)
                                .finalPrice(new BigDecimal("100.00")).build(),
                        PricingLineResult.builder().productExternalId("SKU-DUP").quantity(2)
                                .finalPrice(new BigDecimal("180.00")).build()))
                .build();
        CalculationTrace trace = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, "a".repeat(64), "pb:1", "rs:1",
                Instant.parse("2026-06-01T10:00:00Z"), "Z", PricingContext.builder().build(),
                null, Map.of(), result);
        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        PricingAuditLog tampered = PricingAuditLog.builder()
                .id(77L).uuid("u-77").outputSnapshot(MAPPER.writeValueAsString(result))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED)
                .traceSha256("0".repeat(64)).build();
        when(auditRepo.findById(77L)).thenReturn(Optional.of(tampered));

        assertThatThrownBy(() -> replayService.replay(77L, ReplayMode.STORED_EVIDENCE, false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo("TRACE_INTEGRITY_MISMATCH"));

        PricingAuditLog overflow = PricingAuditLog.builder()
                .id(78L).uuid("u-78").outputSnapshot(MAPPER.writeValueAsString(result))
                .traceStatus(TraceStatus.OVERFLOW).build();
        when(auditRepo.findById(78L)).thenReturn(Optional.of(overflow));

        ModeReplayResult overflowStored = replayService.replay(78L, ReplayMode.STORED_EVIDENCE, false);
        assertThat(overflowStored.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(overflowStored.disambiguatedLineKeys()).containsExactly("0:SKU-DUP", "1:SKU-DUP");
        verify(executionService, never()).replay(any());
        verify(executionService, never()).simulate(any());
    }

    @Test
    @DisplayName("A10: PricingAuditViews.redactReplayResultForCaller scrubs cost keys from replay diffs for non-Admin")
    void pricingAuditViewsRedactsReplayResultForNonAdmin() throws Exception {
        JsonNode recorded = CalculationTraceCodec.exactTreeReader(MAPPER).readTree(
                "{\"finalPrice\":360.00,\"metadata\":{\"unitCost\":55.00,\"marginFraction\":0.2361,\"keep\":\"ok\"}}");
        JsonNode replayed = CalculationTraceCodec.exactTreeReader(MAPPER).readTree(
                "{\"finalPrice\":450.00,\"metadata\":{\"unitCost\":55.00,\"marginFraction\":0.3889,\"keep\":\"ok\"}}");
        CalculationReplayResult raw = new CalculationReplayResult(
                10L, "u-10", CalculationReplayResult.Outcome.MISMATCH, null, "pb:1", "rs:1", "rs:2", 1,
                List.of(new CalculationReplayResult.ElementDifference("lineResults[0]", recorded, replayed)));

        TestCallers.signInUser("rep-3", "CPQ.User");
        CalculationReplayResult redacted = PricingAuditViews.redactReplayResultForCaller(raw);
        assertThat(redacted.differences().get(0).recorded().toString())
                .contains("360.00", "\"keep\":\"ok\"")
                .doesNotContain("unitCost", "marginFraction");

        TestCallers.signInUser("admin-3", "Admin");
        CalculationReplayResult adminResult = PricingAuditViews.redactReplayResultForCaller(raw);
        assertThat(adminResult.differences().get(0).recorded().toString()).contains("unitCost", "marginFraction");
    }

    @Test
    @DisplayName("A10: compareAuditRevisions compares two stored revisions without executing or mutating and redacts cost")
    void compareAuditRevisionsNonMutatingWithCostRedaction() throws Exception {
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = mock(PricingExecutionService.class);
        CalculationReplayService replayService = new CalculationReplayService(auditRepo, executionService, MAPPER);

        PricingResult rev1 = PricingResult.builder()
                .success(true)
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10).finalPrice(new BigDecimal("720.00"))
                        .metadata(Map.of("lineId", "L1", "unitCost", new BigDecimal("55.00"))).build()))
                .build();
        PricingResult rev2 = PricingResult.builder()
                .success(true)
                .lineResults(List.of(PricingLineResult.builder()
                        .productExternalId("SKU-CORE").quantity(10).finalPrice(new BigDecimal("780.00"))
                        .metadata(Map.of("lineId", "L1", "unitCost", new BigDecimal("55.00"))).build()))
                .build();

        when(auditRepo.findById(101L)).thenReturn(Optional.of(PricingAuditLog.builder()
                .id(101L).uuid("u-101").procedureVersion("rs:1").outputSnapshot(MAPPER.writeValueAsString(rev1)).build()));
        when(auditRepo.findById(102L)).thenReturn(Optional.of(PricingAuditLog.builder()
                .id(102L).uuid("u-102").procedureVersion("rs:2").outputSnapshot(MAPPER.writeValueAsString(rev2)).build()));

        ModeReplayResult comparison = replayService.compareAuditRevisions(101L, 102L, false);
        assertThat(comparison.outcome()).isEqualTo(CalculationReplayResult.Outcome.MISMATCH);
        assertThat(comparison.comparisonRevisionId()).isEqualTo("rev-compare-101-vs-102");
        assertThat(comparison.mutatedRecordedAudit()).isFalse();
        assertThat(comparison.costRedacted()).isTrue();
        assertThat(comparison.disambiguatedLineDifferences()).hasSize(1);
        assertThat(comparison.disambiguatedLineDifferences().get(0).lineKey()).isEqualTo("0:SKU-CORE#L1");
        assertThat(MAPPER.writeValueAsString(comparison.disambiguatedLineDifferences())).doesNotContain("unitCost");
        verify(executionService, never()).replay(any());
        verify(executionService, never()).simulate(any());
    }

    private static DeterministicQuoteSnapshot belowFloor72Snapshot() {
        return new DeterministicQuoteSnapshot(
                "Q-1023-440",
                3,
                "sha256:rev3-commercial-digest",
                "USD",
                10,
                new BigDecimal("100.00"),
                new BigDecimal("80.00"),
                new BigDecimal("72.00"),
                new BigDecimal("55.00"),
                "PENDING",
                "DEAL_DESK",
                List.of("MARGIN_BELOW_FLOOR"),
                GUARANTEE_ENDS);
    }

    private static AlternativeOffer offer(
            String offerId,
            String sku,
            String currency,
            String suggestedPrice,
            String winRate,
            boolean eligible,
            boolean current,
            boolean retired,
            LocalDate from,
            LocalDate to) {
        return new AlternativeOffer(
                offerId,
                sku,
                currency,
                new BigDecimal(suggestedPrice),
                new BigDecimal(winRate),
                eligible,
                current,
                retired,
                from,
                to,
                new BigDecimal("55.00"),
                new BigDecimal("73.34"),
                new BigDecimal("0.2949"));
    }

    private static void assertPreserved(AdvisoryComparisonResult result, DeterministicQuoteSnapshot snapshot) {
        assertThat(result.externalModelCallsMade()).isFalse();
        assertThat(result.preservesDeterministicPricing()).isTrue();
        assertThat(result.authorizesQuotedPrice()).isFalse();
        assertThat(result.clearsApprovalRequirement()).isFalse();
        assertThat(result.rankedAlternatives()).isEmpty();
        assertThat(result.preservedCalculatedNetUnitPrice()).isEqualByComparingTo(snapshot.calculatedNetUnitPrice());
        assertThat(result.preservedApprovalState()).isEqualTo(snapshot.approvalState());
        assertThat(result.preservedApprovalTier()).isEqualTo(snapshot.approvalTier());
        assertThat(result.preservedApprovalReasons()).isEqualTo(snapshot.approvalReasons());
        assertThat(result.preservedPriceGuaranteeEndsAt()).isEqualTo(snapshot.priceGuaranteeEndsAt());
    }
}
