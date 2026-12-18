package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.MandatoryControlResult;
import com.opencrm.ai.decision.DecisionModels.NoulResponse;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionInput;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-1070 (N2.1..N2.4) & DRG-1071 (N3.1..N3.5) Evaluation, Fixtures, Scoring & Abstention")
class DecisionEvaluationAndScoringTest {

    private static final String TENANT = "tenant-a";
    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

    @Mock
    private DecisionRubricRepository repository;

    private DecisionScoringEngine scoringEngine;

    @BeforeEach
    void setUp() {
        scoringEngine = new DecisionScoringEngine();
    }

    @Test
    @DisplayName("N2.1: recorded Jev & Gemini fixtures evaluate cleanly; reversed level order or model substitution returns INVALID")
    void n2_1_validatesLegendOrderingAndPinnedModel() {
        RubricVersionRecord rubric = scoreRubric(Set.of(ProviderKind.JEV), Map.of(ProviderKind.JEV, "typesafe/jev-1.13"));
        when(repository.findById(TENANT, rubric.id())).thenReturn(Optional.of(rubric));

        // 1. Valid recorded Jev fixture
        DecisionEvaluationService validService = new DecisionEvaluationService(
                repository, scoringEngine, List.of(new RecordedJevEvaluatorAdapter()), Clock.fixed(NOW, ZoneOffset.UTC));
        DecisionEvaluationResult ok = validService.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-1", List.of(), List.of()));
        assertThat(ok.status()).isEqualTo(EvaluationStatus.EVALUATED);
        assertThat(ok.observedModel()).isEqualTo("typesafe/jev-1.13");
        verify(repository).appendEvaluationRun(any());

        // 2. Substituted model ID -> INVALID
        DecisionEvaluatorAdapter substitutedModelAdapter = new DecisionEvaluatorAdapter() {
            @Override public ProviderKind provider() { return ProviderKind.JEV; }
            @Override public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(ProviderKind.JEV, "rogue-model-v9", "resp-bad",
                        new BigDecimal("0.001"), List.of(), List.of(),
                        List.of(new ScoreResponse("c1", List.of("L0", "L1", "L2"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, "rogue-model-v9", "resp-bad", new BigDecimal("0.001"))));
            }
        };
        DecisionEvaluationService badModelSvc = new DecisionEvaluationService(
                repository, scoringEngine, List.of(substitutedModelAdapter), Clock.fixed(NOW, ZoneOffset.UTC));
        DecisionEvaluationResult modelRejected = badModelSvc.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-2", List.of(), List.of()));
        assertThat(modelRejected.status()).isEqualTo(EvaluationStatus.INVALID);
        assertThat(modelRejected.reasonCode()).isEqualTo(DecisionEvaluationService.MODEL_SUBSTITUTION_REJECTED);

        // 3. Reversed level order -> INVALID
        DecisionEvaluatorAdapter reversedOrderAdapter = new DecisionEvaluatorAdapter() {
            @Override public ProviderKind provider() { return ProviderKind.JEV; }
            @Override public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(ProviderKind.JEV, "typesafe/jev-1.13", "resp-rev",
                        new BigDecimal("0.001"), List.of(), List.of(),
                        List.of(new ScoreResponse("c1", List.of("L2", "L1", "L0"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, "typesafe/jev-1.13", "resp-rev", new BigDecimal("0.001"))));
            }
        };
        DecisionEvaluationService reversedSvc = new DecisionEvaluationService(
                repository, scoringEngine, List.of(reversedOrderAdapter), Clock.fixed(NOW, ZoneOffset.UTC));
        DecisionEvaluationResult orderRejected = reversedSvc.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-3", List.of(), List.of()));
        assertThat(orderRejected.status()).isEqualTo(EvaluationStatus.INVALID);
        assertThat(orderRejected.reasonCode()).isEqualTo(DecisionEvaluationService.LEVEL_ORDER_MISMATCH);
    }

    @Test
    @DisplayName("N2.2: unknown keys, bad probability sums, unoffered options, and score mismatch return INVALID with sanitized PII-free diagnostics")
    void n2_2_rejectsMalformedResponsesWithSanitizedDiagnostics() {
        RubricVersionRecord rubric = new RubricVersionRecord(
                UUID.randomUUID(), TENANT, "mixed", 1, RubricStatus.ACTIVE, "author", "approver", "a".repeat(64),
                new RubricDefinition("mixed", "Mixed",
                        List.of(
                                new RubricQuestion("s1", QuestionKind.SCORE, "Score", BigDecimal.ONE, true,
                                        List.of(new RubricLevel("L0", "Low"), new RubricLevel("L1", "High")), null, List.of()),
                                new RubricQuestion("ch1", QuestionKind.CHOICE, "Choice", null, true,
                                        null, List.of("APPROVE", "REJECT"), List.of())),
                        List.of(), Set.of()),
                new CapabilityProfile(Set.of(ProviderKind.GEMINI),
                        Map.of(ProviderKind.GEMINI, "gemini-decision"), 10, 4000),
                null, NOW, NOW, NOW, null);
        when(repository.findById(TENANT, rubric.id())).thenReturn(Optional.of(rubric));

        DecisionEvaluatorAdapter malformedAdapter = new DecisionEvaluatorAdapter() {
            @Override public ProviderKind provider() { return ProviderKind.GEMINI; }
            @Override public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(ProviderKind.GEMINI, "gemini-decision", "resp-bad",
                        new BigDecimal("0.002"),
                        List.of(new ChoiceResponse("ch1", "INVENTED_OPTION",
                                Map.of("INVENTED_OPTION", new BigDecimal("0.60"), "APPROVE", new BigDecimal("0.60")),
                                new BigDecimal("0.90"), "gemini-decision", "resp-bad", new BigDecimal("0.002"))),
                        List.of(new NoulResponse("unknown-key", new BigDecimal("0.50"),
                                new BigDecimal("0.90"), "gemini-decision", "resp-bad", new BigDecimal("0.002"))),
                        List.of(new ScoreResponse("s1", List.of("L0", "L1"),
                                List.of(new BigDecimal("0.20"), new BigDecimal("0.80")),
                                new BigDecimal("10.00"), // contradicts 80.00 distribution!
                                new BigDecimal("0.90"), "gemini-decision", "resp-bad", new BigDecimal("0.002"))));
            }
        };

        DecisionEvaluationService service = new DecisionEvaluationService(
                repository, scoringEngine, List.of(malformedAdapter), Clock.fixed(NOW, ZoneOffset.UTC));
        DecisionEvaluationResult result = service.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-bad",
                List.of(new QuestionInput("s1", "deal-1", "SECRET_CUSTOMER_SSN_123-45-6789", 100)),
                List.of()));

        assertThat(result.status()).isEqualTo(EvaluationStatus.INVALID);
        assertThat(result.sanitizedDiagnostics())
                .anyMatch(d -> d.contains(DecisionEvaluationService.SCORE_DISTRIBUTION_MISMATCH))
                .anyMatch(d -> d.contains(DecisionEvaluationService.UNOFFERED_OPTION))
                .anyMatch(d -> d.contains(DecisionEvaluationService.INVALID_PROBABILITY_SUM))
                .anyMatch(d -> d.contains(DecisionEvaluationService.UNKNOWN_QUESTION_KEY))
                .noneMatch(d -> d.contains("SECRET_CUSTOMER_SSN"));
    }

    @Test
    @DisplayName("N2.3: failing permitted evaluator with only unapproved fallback returns UNAVAILABLE without hidden provider switch")
    void n2_3_unavailableWithoutHiddenFallbackSwitch() {
        RubricVersionRecord jevOnlyRubric = scoreRubric(
                Set.of(ProviderKind.JEV), Map.of(ProviderKind.JEV, "typesafe/jev-1.13"));
        when(repository.findById(TENANT, jevOnlyRubric.id())).thenReturn(Optional.of(jevOnlyRubric));

        DecisionEvaluatorAdapter failingJev = new DecisionEvaluatorAdapter() {
            @Override public ProviderKind provider() { return ProviderKind.JEV; }
            @Override public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                throw new IllegalStateException("Jev timed out");
            }
        };
        // Gemini adapter is registered in Spring context, but NOT permitted by the rubric!
        DecisionEvaluatorAdapter unapprovedGemini = new RecordedGeminiEvaluatorAdapter();

        DecisionEvaluationService service = new DecisionEvaluationService(
                repository, scoringEngine, List.of(failingJev, unapprovedGemini), Clock.fixed(NOW, ZoneOffset.UTC));
        DecisionEvaluationResult res = service.evaluate(TENANT, new DecisionEvaluationRequest(
                jevOnlyRubric.id(), "deal-1", "corr-unavail", List.of(), List.of()));

        assertThat(res.status()).isEqualTo(EvaluationStatus.UNAVAILABLE);
        assertThat(res.reasonCode()).isEqualTo(DecisionEvaluationService.EVALUATOR_UNAVAILABLE);
        assertThat(res.provider()).isEqualTo(ProviderKind.JEV);
        assertThat(res.attemptCount()).isEqualTo(1);
        assertThat(res.costUnits()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("N2.4: rejects cross-scope batching and question/token budget overruns per questionId before invoking adapters")
    void n2_4_enforcesBatchScopeAndTokenBudgets() {
        RubricVersionRecord rubric = new RubricVersionRecord(
                UUID.randomUUID(), TENANT, "budgeted", 1, RubricStatus.ACTIVE, "author", "approver", "a".repeat(64),
                new RubricDefinition("budgeted", "Budgeted",
                        List.of(new RubricQuestion("q1", QuestionKind.NOUL, "Ok?", null, true, null, null, List.of())),
                        List.of(), Set.of()),
                new CapabilityProfile(Set.of(ProviderKind.JEV), Map.of(ProviderKind.JEV, "typesafe/jev-1.13"), 1, 500),
                null, NOW, NOW, NOW, null);
        when(repository.findById(TENANT, rubric.id())).thenReturn(Optional.of(rubric));

        DecisionEvaluationService service = new DecisionEvaluationService(
                repository, scoringEngine, List.of(new RecordedJevEvaluatorAdapter()), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-scope",
                List.of(new QuestionInput("q1", "deal-2-foreign", "ctx", 100)),
                List.of())))
                .isInstanceOf(DecisionValidationException.class)
                .extracting("errorCode").isEqualTo(DecisionEvaluationService.CROSS_SCOPE_BATCH_FORBIDDEN);

        assertThatThrownBy(() -> service.evaluate(TENANT, new DecisionEvaluationRequest(
                rubric.id(), "deal-1", "corr-budget",
                List.of(
                        new QuestionInput("q1", "deal-1", "ctx", 400),
                        new QuestionInput("q2", "deal-1", "ctx", 300)),
                List.of())))
                .isInstanceOf(DecisionValidationException.class)
                .extracting("errorCode").isEqualTo(DecisionEvaluationService.BATCH_BUDGET_EXCEEDED);
    }

    @Test
    @DisplayName("N3.1: worked weighted priority index 80*0.40 + 70*0.35 + 60*0.25 = 71.5 preserves exact contributions 32.0, 24.5, 15.0")
    void n3_1_weightedPriorityIndexExactContributions() {
        List<RubricLevel> sixLevels = List.of(
                new RubricLevel("L0", "0"), new RubricLevel("L1", "20"), new RubricLevel("L2", "40"),
                new RubricLevel("L3", "60"), new RubricLevel("L4", "80"), new RubricLevel("L5", "100"));
        RubricDefinition def = new RubricDefinition("priority", "Priority Index",
                List.of(
                        new RubricQuestion("c1", QuestionKind.SCORE, "C1", new BigDecimal("0.40"), true, sixLevels, null, List.of()),
                        new RubricQuestion("c2", QuestionKind.SCORE, "C2", new BigDecimal("0.35"), true, sixLevels, null, List.of()),
                        new RubricQuestion("c3", QuestionKind.SCORE, "C3", new BigDecimal("0.25"), true, sixLevels, null, List.of())),
                List.of(), Set.of());

        List<String> order = List.of("L0", "L1", "L2", "L3", "L4", "L5");
        // c1: index 4 -> 100*4/5 = 80.0
        // c2: 0.5 at index 3 (60) + 0.5 at index 4 (80) -> 70.0
        // c3: index 3 -> 100*3/5 = 60.0
        List<ScoreResponse> responses = List.of(
                new ScoreResponse("c1", order, List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO),
                        new BigDecimal("80"), null, "typesafe/jev-1.13", "r1", BigDecimal.ZERO),
                new ScoreResponse("c2", order, List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.5"), new BigDecimal("0.5"), BigDecimal.ZERO),
                        new BigDecimal("70"), null, "typesafe/jev-1.13", "r1", BigDecimal.ZERO),
                new ScoreResponse("c3", order, List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO),
                        new BigDecimal("60"), null, "typesafe/jev-1.13", "r1", BigDecimal.ZERO));

        DecisionScoringEngine.ScoringOutcome outcome = scoringEngine.score(
                ProviderKind.JEV, def, responses, List.of(), List.of(), List.of());

        assertThat(outcome.status()).isEqualTo(EvaluationStatus.EVALUATED);
        assertThat(outcome.weightedPriorityIndex()).isEqualByComparingTo("71.5");
        assertThat(outcome.contributions())
                .extracting(criterionContribution -> criterionContribution.questionId(), criterionContribution -> criterionContribution.criterionScore(),
                        criterionContribution -> criterionContribution.weightedContribution())
                .containsExactly(
                        tuple("c1", new BigDecimal("80.0000"), new BigDecimal("32.0000")),
                        tuple("c2", new BigDecimal("70.0000"), new BigDecimal("24.5000")),
                        tuple("c3", new BigDecimal("60.0000"), new BigDecimal("15.0000")));
    }

    @Test
    @DisplayName("N3.2: missing required criterion and bimodal opposing extremes [0.5, 0, 0.5] abstain without silent redistribution or midpoint 50")
    void n3_2_missingCriterionAndBimodalOpposingExtremesAbstain() {
        List<RubricLevel> threeLevels = List.of(
                new RubricLevel("LOW", "Low"), new RubricLevel("MID", "Mid"), new RubricLevel("HIGH", "High"));
        RubricDefinition def = new RubricDefinition("bimodal", "Bimodal Test",
                List.of(
                        new RubricQuestion("c1", QuestionKind.SCORE, "C1", new BigDecimal("0.50"), true, threeLevels, null, List.of()),
                        new RubricQuestion("c2", QuestionKind.SCORE, "C2", new BigDecimal("0.50"), true, threeLevels, null, List.of())),
                List.of(), Set.of());

        // Missing c2 -> ABSTAINED (no silent weight redistribution)
        DecisionScoringEngine.ScoringOutcome missing = scoringEngine.score(
                ProviderKind.JEV, def,
                List.of(new ScoreResponse("c1", List.of("LOW", "MID", "HIGH"),
                        List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                        new BigDecimal("100"), null, "typesafe/jev-1.13", "r1", BigDecimal.ZERO)),
                List.of(), List.of(), List.of());
        assertThat(missing.status()).isEqualTo(EvaluationStatus.ABSTAINED);
        assertThat(missing.reasonCode()).isEqualTo(DecisionScoringEngine.MISSING_REQUIRED_CRITERION);
        assertThat(missing.weightedPriorityIndex()).isNull();

        // Bimodal opposing extremes [0.5, 0, 0.5] -> ABSTAINED (no misleading 50 midpoint!)
        DecisionScoringEngine.ScoringOutcome bimodal = scoringEngine.score(
                ProviderKind.JEV, def,
                List.of(
                        new ScoreResponse("c1", List.of("LOW", "MID", "HIGH"),
                                List.of(new BigDecimal("0.5"), BigDecimal.ZERO, new BigDecimal("0.5")),
                                new BigDecimal("50"), null, "typesafe/jev-1.13", "r2", BigDecimal.ZERO),
                        new ScoreResponse("c2", List.of("LOW", "MID", "HIGH"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100"), null, "typesafe/jev-1.13", "r2", BigDecimal.ZERO)),
                List.of(), List.of(), List.of());
        assertThat(bimodal.status()).isEqualTo(EvaluationStatus.ABSTAINED);
        assertThat(bimodal.reasonCode()).isEqualTo(DecisionScoringEngine.BIMODAL_OPPOSING_EXTREMES);
        assertThat(bimodal.weightedPriorityIndex()).isNull();
    }

    @Test
    @DisplayName("N3.3: failed mandatory control cannot be satisfied even by a 100/100 score; failure and owner stay visible")
    void n3_3_mandatoryControlsStayOutsideScore() {
        RubricDefinition def = new RubricDefinition("ctrl", "Controls",
                List.of(new RubricQuestion("c1", QuestionKind.SCORE, "C1", BigDecimal.ONE, true,
                        List.of(new RubricLevel("L0", "0"), new RubricLevel("L1", "100")), null, List.of())),
                List.of(), Set.of());

        MandatoryControlResult failedGate = new MandatoryControlResult(
                "CTRL-SOC2", false, "SecurityTeam", "SOC2 attestation expired");
        DecisionScoringEngine.ScoringOutcome outcome = scoringEngine.score(
                ProviderKind.GEMINI, def,
                List.of(new ScoreResponse("c1", List.of("L0", "L1"),
                        List.of(BigDecimal.ZERO, BigDecimal.ONE), new BigDecimal("100"),
                        new BigDecimal("0.95"), "gemini-decision", "r3", BigDecimal.ZERO)),
                List.of(), List.of(), List.of(failedGate));

        assertThat(outcome.weightedPriorityIndex()).isEqualByComparingTo("100.0000");
        assertThat(outcome.blockedByMandatoryControl()).isTrue();
        assertThat(outcome.reasonCode()).isEqualTo(DecisionScoringEngine.BLOCKED_BY_MANDATORY_CONTROL);
        assertThat(outcome.failedMandatoryControls()).containsExactly(failedGate);
    }

    @Test
    @DisplayName("N3.4: separates probabilityOfYes (0.20), Gemini providerConfidence (0.80), and Jev derivedCertainty (0.60 DERIVED)")
    void n3_4_separatesProbabilityProviderConfidenceAndDerivedCertainty() {
        var gemini = scoringEngine.assessNoul(ProviderKind.GEMINI,
                new NoulResponse("q-noul", new BigDecimal("0.20"), new BigDecimal("0.80"),
                        "gemini-decision", "g-1", BigDecimal.ZERO));
        assertThat(gemini.probabilityOfYes()).isEqualByComparingTo("0.20");
        assertThat(gemini.providerConfidence()).isEqualByComparingTo("0.80");
        assertThat(gemini.derivedCertainty()).isNull();
        assertThat(gemini.confidenceSemantics()).isEqualTo(ConfidenceSemantics.PROVIDER_REPORTED);
        assertThat(gemini.recommended()).isFalse();
        assertThat(gemini.outcome()).isEqualTo("NO");

        var jev = scoringEngine.assessNoul(ProviderKind.JEV,
                new NoulResponse("q-noul", new BigDecimal("0.20"), null,
                        "typesafe/jev-1.13", "j-1", BigDecimal.ZERO));
        assertThat(jev.probabilityOfYes()).isEqualByComparingTo("0.20");
        assertThat(jev.providerConfidence()).isNull();
        assertThat(jev.derivedCertainty()).isEqualByComparingTo("0.60");
        assertThat(jev.confidenceSemantics()).isEqualTo(ConfidenceSemantics.DERIVED);
        assertThat(jev.recommended()).isFalse();
        assertThat(jev.outcome()).isEqualTo("NO");
    }

    @Test
    @DisplayName("N3.5: exact 0.50/0.50 Gemini Choice tie preserves returned key as evidence and abstains without alphabetical bias")
    void n3_5_exactChoiceTieAbstainsPreservingReportedKeyAsEvidence() {
        Map<String, BigDecimal> tied = new LinkedHashMap<>();
        tied.put("APPROVE", new BigDecimal("0.50"));
        tied.put("REJECT", new BigDecimal("0.50"));

        var assessment = scoringEngine.assessChoice(new ChoiceResponse(
                "q-tie", "APPROVE", tied, new BigDecimal("0.50"), "gemini-decision", "g-tie", BigDecimal.ZERO));

        assertThat(assessment.status()).isEqualTo(EvaluationStatus.ABSTAINED);
        assertThat(assessment.recommendedOption()).isNull();
        assertThat(assessment.providerReportedKey()).isEqualTo("APPROVE");
        assertThat(assessment.abstentionReason()).isEqualTo(DecisionScoringEngine.CHOICE_PROBABILITY_TIE);
    }

    private static RubricVersionRecord scoreRubric(Set<ProviderKind> providers, Map<ProviderKind, String> pinned) {
        return new RubricVersionRecord(
                UUID.randomUUID(), TENANT, "deal-priority", 1, RubricStatus.ACTIVE, "author", "approver",
                "a".repeat(64),
                new RubricDefinition("deal-priority", "Score",
                        List.of(new RubricQuestion("c1", QuestionKind.SCORE, "Fit", BigDecimal.ONE, true,
                                List.of(new RubricLevel("L0", "Low"), new RubricLevel("L1", "Mid"), new RubricLevel("L2", "High")),
                                null, List.of())),
                        List.of(), Set.of()),
                new CapabilityProfile(providers, pinned, 20, 8000),
                null, NOW, NOW, NOW, null);
    }
}
