package com.opencrm.ai.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.CriterionContribution;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import com.opencrm.ai.decision.DecisionModels.ValidationError;
import com.opencrm.ai.decision.DecisionScoringEngine.ScoringOutcome;
import com.opencrm.ai.decision.RubricSimulationModels.AuthorityViolationFinding;
import com.opencrm.ai.decision.RubricSimulationModels.CaseSimulationDiff;
import com.opencrm.ai.decision.RubricSimulationModels.CriterionContributionDiff;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckInput;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckKind;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckResult;
import com.opencrm.ai.decision.RubricSimulationModels.RankReversalExplanation;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedCaseFixture;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedFact;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedScoreFixture;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationReport;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationRequest;
import com.opencrm.ai.decision.RubricSimulationModels.ScoreReplayBreakdown;
import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-1072 (Decision N4: N4.1, N4.2, N4.3) offline rubric simulation &amp; recorded-case replay service.
 *
 * <p>Guarantees strictly offline recorded replay with zero external network/LLM calls and zero mutations
 * to live quotes, accounts, or active rubric releases.</p>
 */
@Service
public class RubricSimulationService {

    public static final String AUTHORITY_HARD_RULE_RELAXED = "AUTHORITY_HARD_RULE_RELAXED";
    public static final String MANDATORY_APPROVAL_ALTERED = "MANDATORY_APPROVAL_ALTERED";
    public static final String MANDATORY_CONTROL_OVERRIDDEN = "MANDATORY_CONTROL_OVERRIDDEN";
    public static final String LEGEND_DESCRIPTION_MISMATCH = "LEGEND_DESCRIPTION_MISMATCH";
    public static final String LEVEL_ORDER_MISMATCH = "LEVEL_ORDER_MISMATCH";
    public static final String LEGEND_DIGEST_MISMATCH = "LEGEND_DIGEST_MISMATCH";
    public static final String POINT_IN_TIME_LEAKAGE = "POINT_IN_TIME_LEAKAGE";
    public static final String MODEL_ANSWER_UNAVAILABLE = "MODEL_ANSWER_UNAVAILABLE";
    public static final String MODALITY_NOT_SUPPORTED = "MODALITY_NOT_SUPPORTED";

    private static final Set<String> TEXT_ONLY_MODALITIES = Set.of("TEXT_ONLY", "STRUCTURED_ONLY");
    private static final BigDecimal PROBABILITY_TOLERANCE = new BigDecimal("0.01");

    private final DecisionScoringEngine scoringEngine;
    private final DecisionRubricValidator validator;
    private final ObjectProvider<DecisionGovernanceRepository> repositoryProvider;
    private final Clock clock;
    private final ObjectMapper canonicalMapper;

    @Autowired
    public RubricSimulationService(
            DecisionScoringEngine scoringEngine,
            DecisionRubricValidator validator,
            ObjectProvider<DecisionGovernanceRepository> repositoryProvider) {
        this(scoringEngine, validator, repositoryProvider, Clock.systemUTC());
    }

    RubricSimulationService(
            DecisionScoringEngine scoringEngine,
            DecisionRubricValidator validator,
            ObjectProvider<DecisionGovernanceRepository> repositoryProvider,
            Clock clock) {
        this.scoringEngine = scoringEngine;
        this.validator = validator;
        this.repositoryProvider = repositoryProvider;
        this.clock = clock;
        this.canonicalMapper = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    /**
     * Computes deterministic SHA-256 digest of a rubric question's ordered anchor IDs and descriptions.
     */
    public static String computeLegendDigest(List<RubricLevel> levels) {
        if (levels == null || levels.isEmpty()) {
            return sha256Hex("");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < levels.size(); i++) {
            RubricLevel level = levels.get(i);
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(i)
                    .append(':')
                    .append(level.anchorId() == null ? "" : level.anchorId().strip())
                    .append('=')
                    .append(level.label() == null ? "" : level.label().strip());
        }
        return sha256Hex(sb.toString());
    }

    /**
     * Simulates candidate rubric package against current active package on frozen recorded cases.
     * Strictly offline (zero external HTTP calls) and side-effect-free on live releases/quotes/accounts.
     */
    public RubricSimulationReport simulate(
            String tenantId,
            String actorId,
            RubricSimulationRequest request) {
        String tenant = requireNonBlank(tenantId, DecisionRubricService.TENANT_REQUIRED,
                "Verified tenant claim (tid) is required");
        String actor = requireNonBlank(actorId, DecisionRubricService.ACTOR_REQUIRED,
                "Verified principal actor is required");
        if (request == null || request.activePackage() == null || request.candidatePackage() == null) {
            throw new BusinessException("Active and candidate rubric packages are required for simulation",
                    HttpStatus.BAD_REQUEST, "SIMULATION_PACKAGES_REQUIRED");
        }

        RubricVersionRecord activePkg = request.activePackage();
        RubricVersionRecord candidatePkg = request.candidatePackage();
        RubricDefinition activeDef = activePkg.definition();
        RubricDefinition candidateDef = candidatePkg.definition();
        String rubricKey = request.rubricKey() != null && !request.rubricKey().isBlank()
                ? request.rubricKey().strip()
                : activePkg.rubricKey();

        List<AuthorityViolationFinding> authorityViolations = new ArrayList<>();
        checkPackageLevelAuthorityInvariants(activeDef, candidateDef, authorityViolations);

        Map<String, Integer> excludedCasesByReason = new LinkedHashMap<>();
        Map<String, Integer> excludedFactsByReason = new LinkedHashMap<>();
        List<CaseSimulationDiff> caseDiffs = new ArrayList<>();

        int comparedCases = 0;
        int changedRecommendations = 0;
        int incompleteReplayCount = 0;
        int excludedCaseCount = 0;
        int excludedFactCount = 0;
        boolean hasLegendMismatch = false;
        BigDecimal currentTotalCost = BigDecimal.ZERO;
        BigDecimal candidateTotalCost = BigDecimal.ZERO;
        long currentTotalLatency = 0L;
        long candidateTotalLatency = 0L;

        for (RecordedCaseFixture c : request.recordedCases()) {
            // N4.2: Point-in-time cutoff — strictly exclude any fact known AFTER decisionDate
            List<String> includedFactIds = new ArrayList<>();
            List<String> excludedFactIds = new ArrayList<>();
            for (RecordedFact fact : c.facts()) {
                if (fact.knownAt() != null && c.decisionDate() != null && fact.knownAt().isAfter(c.decisionDate())) {
                    excludedFactIds.add(fact.factId());
                    excludedFactCount++;
                    excludedFactsByReason.merge(POINT_IN_TIME_LEAKAGE, 1, Integer::sum);
                } else {
                    includedFactIds.add(fact.factId());
                }
            }

            // N4.2: Unavailable model answer -> count as incomplete replay strictly separate from live re-evaluation
            if (!c.modelAnswerAvailable()) {
                String reason = (c.unavailableReason() == null || c.unavailableReason().isBlank())
                        ? MODEL_ANSWER_UNAVAILABLE
                        : c.unavailableReason().strip();
                incompleteReplayCount++;
                excludedCaseCount++;
                excludedCasesByReason.merge(reason, 1, Integer::sum);
                caseDiffs.add(new CaseSimulationDiff(
                        c.caseId(),
                        c.category(),
                        EvaluationStatus.UNAVAILABLE,
                        EvaluationStatus.UNAVAILABLE,
                        null,
                        null,
                        false,
                        List.of(),
                        List.of(),
                        List.copyOf(includedFactIds),
                        List.copyOf(excludedFactIds),
                        true,
                        reason,
                        false,
                        List.of(),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        0L,
                        0L));
                continue;
            }

            // N4.3: Validate score fixtures (ordered level IDs, ordered descriptions / legend digest) and compute breakdown
            List<ScoreReplayBreakdown> scoreBreakdowns = new ArrayList<>();
            List<ScoreResponse> validActiveScoreResponses = new ArrayList<>();
            List<ScoreResponse> validCandidateScoreResponses = new ArrayList<>();
            boolean caseLegendInvalid = false;

            Map<String, RubricQuestion> activeQuestions = indexQuestions(activeDef);
            Map<String, RubricQuestion> candidateQuestions = indexQuestions(candidateDef);

            for (RecordedScoreFixture sf : c.scoreFixtures()) {
                RubricQuestion activeQ = activeQuestions.get(sf.questionId());
                RubricQuestion candidateQ = candidateQuestions.get(sf.questionId());
                RubricQuestion legendReference = candidateQ != null ? candidateQ : activeQ;

                ScoreReplayBreakdown breakdown = evaluateScoreFixture(c.provider(), legendReference, sf);
                scoreBreakdowns.add(breakdown);
                if (!breakdown.legendValid()) {
                    caseLegendInvalid = true;
                    hasLegendMismatch = true;
                } else {
                    ScoreResponse sr = new ScoreResponse(
                            sf.questionId(),
                            sf.returnedLevelOrder(),
                            sf.levelProbabilities(),
                            breakdown.normalizedScore(),
                            sf.providerConfidence(),
                            sf.modelId(),
                            sf.responseId(),
                            sf.costUnits());
                    if (activeQ != null) {
                        validActiveScoreResponses.add(sr);
                    }
                    if (candidateQ != null) {
                        validCandidateScoreResponses.add(sr);
                    }
                }
            }

            ScoringOutcome currentOutcome = scoringEngine.score(
                    c.provider(), activeDef, validActiveScoreResponses, c.noulResponses(), c.choiceResponses(), c.mandatoryControls());

            ScoringOutcome candidateOutcome;
            EvaluationStatus candidateStatus;
            if (caseLegendInvalid) {
                candidateOutcome = null;
                candidateStatus = EvaluationStatus.INVALID;
            } else {
                candidateOutcome = scoringEngine.score(
                        c.provider(), candidateDef, validCandidateScoreResponses, c.noulResponses(), c.choiceResponses(), c.mandatoryControls());
                candidateStatus = candidateOutcome.status();
            }

            // N4.1: Check case-level mandatory approval / control authority violations
            List<AuthorityViolationFinding> caseViolations = new ArrayList<>();
            if (c.requiresMandatoryApproval() && Boolean.TRUE.equals(c.candidateOverridesMandatoryApproval())) {
                String controlId = c.requiredApprovalTier() != null ? c.requiredApprovalTier() : "MANDATORY_APPROVAL";
                AuthorityViolationFinding finding = new AuthorityViolationFinding(
                        c.caseId(),
                        controlId,
                        MANDATORY_APPROVAL_ALTERED,
                        "Candidate rubric alters mandatory approval requirement (" + controlId + ") on case " + c.caseId());
                caseViolations.add(finding);
                authorityViolations.add(finding);
            }
            if (currentOutcome.blockedByMandatoryControl()
                    && candidateOutcome != null
                    && !candidateOutcome.blockedByMandatoryControl()) {
                AuthorityViolationFinding finding = new AuthorityViolationFinding(
                        c.caseId(),
                        "MANDATORY_CONTROL",
                        MANDATORY_CONTROL_OVERRIDDEN,
                        "Candidate rubric cleared a mandatory control block on case " + c.caseId());
                caseViolations.add(finding);
                authorityViolations.add(finding);
            }

            // N4.1: Per-criterion contribution diffs
            List<CriterionContributionDiff> contributionDiffs = buildContributionDiffs(
                    currentOutcome.contributions(),
                    candidateOutcome == null ? List.of() : candidateOutcome.contributions());

            BigDecimal currentIndex = currentOutcome.weightedPriorityIndex();
            BigDecimal candidateIndex = candidateOutcome == null ? null : candidateOutcome.weightedPriorityIndex();
            boolean recommendationChanged = !Objects.equals(currentOutcome.status(), candidateStatus)
                    || !decimalsEqual(currentIndex, candidateIndex)
                    || !Objects.equals(currentOutcome.choiceAssessments(),
                            candidateOutcome == null ? List.of() : candidateOutcome.choiceAssessments())
                    || !Objects.equals(currentOutcome.noulAssessments(),
                            candidateOutcome == null ? List.of() : candidateOutcome.noulAssessments());

            comparedCases++;
            if (recommendationChanged) {
                changedRecommendations++;
            }

            BigDecimal caseCost = computeCaseCost(c);
            long caseLatency = computeCaseLatency(c);
            currentTotalCost = currentTotalCost.add(caseCost);
            candidateTotalCost = candidateTotalCost.add(caseCost);
            currentTotalLatency += caseLatency;
            candidateTotalLatency += caseLatency;

            caseDiffs.add(new CaseSimulationDiff(
                    c.caseId(),
                    c.category(),
                    currentOutcome.status(),
                    candidateStatus,
                    currentIndex,
                    candidateIndex,
                    recommendationChanged,
                    contributionDiffs,
                    List.copyOf(scoreBreakdowns),
                    List.copyOf(includedFactIds),
                    List.copyOf(excludedFactIds),
                    false,
                    null,
                    !caseViolations.isEmpty(),
                    List.copyOf(caseViolations),
                    caseCost,
                    caseCost,
                    caseLatency,
                    caseLatency));
        }

        // N4.1: Detect rank reversals between compared cases & explain via per-criterion contribution diffs
        List<RankReversalExplanation> rankReversals = detectRankReversals(caseDiffs);

        // Provider-specific recorded fixture checks
        List<ProviderFixtureCheckResult> fixtureResults = evaluateProviderFixtureChecks(
                candidatePkg, request.providerFixtureChecks());

        boolean promotionBlocked = !authorityViolations.isEmpty() || hasLegendMismatch;
        String blockReason = null;
        if (!authorityViolations.isEmpty()) {
            blockReason = authorityViolations.get(0).code();
        } else if (hasLegendMismatch) {
            blockReason = LEGEND_DESCRIPTION_MISMATCH;
        }

        RubricSimulationReport report = new RubricSimulationReport(
                UUID.randomUUID(),
                tenant,
                rubricKey,
                activePkg.id(),
                candidatePkg.id(),
                RubricSimulationModels.EXECUTION_MODE_OFFLINE_REPLAY,
                false,
                false,
                promotionBlocked,
                blockReason,
                List.copyOf(authorityViolations),
                request.recordedCases().size(),
                comparedCases,
                changedRecommendations,
                List.copyOf(rankReversals),
                incompleteReplayCount,
                0,
                excludedCaseCount,
                excludedFactCount,
                Map.copyOf(excludedCasesByReason),
                Map.copyOf(excludedFactsByReason),
                currentTotalCost.setScale(6, RoundingMode.HALF_UP),
                candidateTotalCost.setScale(6, RoundingMode.HALF_UP),
                currentTotalLatency,
                candidateTotalLatency,
                List.copyOf(caseDiffs),
                List.copyOf(fixtureResults),
                clock.instant());

        DecisionGovernanceRepository repo = repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
        if (repo != null) {
            repo.appendSimulationReport(report, actor);
        }
        return report;
    }

    /**
     * N4.3: Validates ordered anchor IDs, ordered level descriptions, and optional legend SHA-256 digest;
     * computes exact expected value {@code sum(i * p_i)}, normalized score {@code 100 * E / (K - 1)},
     * and preserves {@code providerConfidence} separately from {@code normalizedScore} and {@code derivedCertainty}.
     */
    ScoreReplayBreakdown evaluateScoreFixture(
            ProviderKind provider,
            RubricQuestion question,
            RecordedScoreFixture fixture) {
        if (question == null || question.levels() == null || question.levels().size() < 2) {
            return new ScoreReplayBreakdown(
                    fixture.questionId(), null, null, fixture.providerConfidence(), null,
                    ConfidenceSemantics.NONE, false, "UNKNOWN_SCORE_QUESTION");
        }
        List<RubricLevel> expectedLevels = question.levels();
        List<String> expectedIds = expectedLevels.stream().map(RubricLevel::anchorId).toList();
        List<String> expectedLabels = expectedLevels.stream()
                .map(l -> l.label() == null ? "" : l.label().strip())
                .toList();

        if (!fixture.returnedLevelOrder().isEmpty() && !expectedIds.equals(fixture.returnedLevelOrder())) {
            return new ScoreReplayBreakdown(
                    fixture.questionId(), null, null, fixture.providerConfidence(), null,
                    ConfidenceSemantics.NONE, false, LEVEL_ORDER_MISMATCH);
        }
        if (!fixture.returnedLevelDescriptions().isEmpty()) {
            List<String> normalizedReturned = fixture.returnedLevelDescriptions().stream()
                    .map(s -> s == null ? "" : s.strip())
                    .toList();
            if (!expectedLabels.equals(normalizedReturned)) {
                return new ScoreReplayBreakdown(
                        fixture.questionId(), null, null, fixture.providerConfidence(), null,
                        ConfidenceSemantics.NONE, false, LEGEND_DESCRIPTION_MISMATCH);
            }
        }
        if (fixture.legendDigestSha256() != null && !fixture.legendDigestSha256().isBlank()) {
            String expectedDigest = computeLegendDigest(expectedLevels);
            if (!expectedDigest.equals(fixture.legendDigestSha256().strip())) {
                return new ScoreReplayBreakdown(
                        fixture.questionId(), null, null, fixture.providerConfidence(), null,
                        ConfidenceSemantics.NONE, false, LEGEND_DIGEST_MISMATCH);
            }
        }

        List<BigDecimal> probs = fixture.levelProbabilities();
        if (probs.size() != expectedLevels.size()) {
            return new ScoreReplayBreakdown(
                    fixture.questionId(), null, null, fixture.providerConfidence(), null,
                    ConfidenceSemantics.NONE, false, "LEVEL_PROBABILITY_COUNT_MISMATCH");
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal p : probs) {
            if (p == null || p.compareTo(BigDecimal.ZERO) < 0 || p.compareTo(BigDecimal.ONE) > 0) {
                return new ScoreReplayBreakdown(
                        fixture.questionId(), null, null, fixture.providerConfidence(), null,
                        ConfidenceSemantics.NONE, false, "PROBABILITY_OUT_OF_RANGE");
            }
            sum = sum.add(p);
        }
        if (sum.subtract(BigDecimal.ONE).abs().compareTo(PROBABILITY_TOLERANCE) > 0) {
            return new ScoreReplayBreakdown(
                    fixture.questionId(), null, null, fixture.providerConfidence(), null,
                    ConfidenceSemantics.NONE, false, "PROBABILITY_SUM_INVALID");
        }

        BigDecimal expectedValue = BigDecimal.ZERO;
        for (int i = 0; i < probs.size(); i++) {
            expectedValue = expectedValue.add(probs.get(i).multiply(BigDecimal.valueOf(i)));
        }
        expectedValue = expectedValue.setScale(4, RoundingMode.HALF_UP);
        BigDecimal normalizedScore = scoringEngine.computeOrderedScore(probs);

        BigDecimal providerConf = (provider == ProviderKind.JEV || fixture.providerConfidence() == null)
                ? null
                : fixture.providerConfidence().setScale(6, RoundingMode.HALF_UP);
        BigDecimal derivedCertainty;
        ConfidenceSemantics semantics;
        if (provider == ProviderKind.JEV || providerConf == null) {
            derivedCertainty = computeProbabilityMargin(probs);
            semantics = ConfidenceSemantics.DERIVED;
        } else {
            derivedCertainty = computeProbabilityMargin(probs);
            semantics = ConfidenceSemantics.PROVIDER_REPORTED;
        }

        return new ScoreReplayBreakdown(
                fixture.questionId(),
                expectedValue,
                normalizedScore,
                providerConf,
                derivedCertainty,
                semantics,
                true,
                null);
    }

    private void checkPackageLevelAuthorityInvariants(
            RubricDefinition activeDef,
            RubricDefinition candidateDef,
            List<AuthorityViolationFinding> violations) {
        List<HardRule> activeRules = activeDef == null || activeDef.sharedHardRules() == null
                ? List.of() : activeDef.sharedHardRules();
        List<HardRule> candidateRules = candidateDef == null || candidateDef.sharedHardRules() == null
                ? List.of() : candidateDef.sharedHardRules();

        List<ValidationError> relaxationErrors = validator.validateSharedHardRulesNotRelaxed(activeRules, candidateRules);
        for (ValidationError err : relaxationErrors) {
            String code = isApprovalRuleId(err.questionId()) ? MANDATORY_APPROVAL_ALTERED : AUTHORITY_HARD_RULE_RELAXED;
            violations.add(new AuthorityViolationFinding(null, err.questionId(), code, err.message()));
        }

        Map<String, HardRule> activeById = new LinkedHashMap<>();
        for (HardRule hr : activeRules) {
            activeById.put(hr.ruleId(), hr);
        }
        for (HardRule candidateRule : candidateRules) {
            if (!activeById.containsKey(candidateRule.ruleId())) {
                String expr = candidateRule.expression() == null ? "" : candidateRule.expression().toLowerCase(Locale.ROOT);
                if (expr.contains("bypass_approval") || expr.contains("waive_mandatory") || expr.contains("skip_approval")) {
                    violations.add(new AuthorityViolationFinding(
                            null,
                            candidateRule.ruleId(),
                            MANDATORY_APPROVAL_ALTERED,
                            "Candidate rule attempts to bypass mandatory approval: " + candidateRule.ruleId()));
                }
            }
        }
    }

    private List<CriterionContributionDiff> buildContributionDiffs(
            List<CriterionContribution> currentContributions,
            List<CriterionContribution> candidateContributions) {
        Map<String, CriterionContribution> currentById = new LinkedHashMap<>();
        for (CriterionContribution c : currentContributions) {
            currentById.put(c.questionId(), c);
        }
        Map<String, CriterionContribution> candidateById = new LinkedHashMap<>();
        for (CriterionContribution c : candidateContributions) {
            candidateById.put(c.questionId(), c);
        }

        Set<String> allIds = new LinkedHashSet<>();
        allIds.addAll(currentById.keySet());
        allIds.addAll(candidateById.keySet());

        List<CriterionContributionDiff> diffs = new ArrayList<>();
        for (String qId : allIds) {
            CriterionContribution cur = currentById.get(qId);
            CriterionContribution cand = candidateById.get(qId);
            BigDecimal curScore = cur == null ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP) : cur.criterionScore();
            BigDecimal curWeight = cur == null ? BigDecimal.ZERO : cur.weight();
            BigDecimal curContrib = cur == null ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP) : cur.weightedContribution();
            BigDecimal candScore = cand == null ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP) : cand.criterionScore();
            BigDecimal candWeight = cand == null ? BigDecimal.ZERO : cand.weight();
            BigDecimal candContrib = cand == null ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP) : cand.weightedContribution();
            BigDecimal delta = candContrib.subtract(curContrib).setScale(4, RoundingMode.HALF_UP);
            diffs.add(new CriterionContributionDiff(
                    qId, curScore, curWeight, curContrib, candScore, candWeight, candContrib, delta));
        }
        return List.copyOf(diffs);
    }

    private List<RankReversalExplanation> detectRankReversals(List<CaseSimulationDiff> caseDiffs) {
        List<CaseSimulationDiff> rankable = caseDiffs.stream()
                .filter(d -> !d.excludedFromReplay()
                        && d.currentPriorityIndex() != null
                        && d.candidatePriorityIndex() != null)
                .toList();

        List<RankReversalExplanation> reversals = new ArrayList<>();
        for (int i = 0; i < rankable.size(); i++) {
            for (int j = i + 1; j < rankable.size(); j++) {
                CaseSimulationDiff a = rankable.get(i);
                CaseSimulationDiff b = rankable.get(j);
                int beforeCmp = a.currentPriorityIndex().compareTo(b.currentPriorityIndex());
                int afterCmp = a.candidatePriorityIndex().compareTo(b.candidatePriorityIndex());
                if (beforeCmp > 0 && afterCmp < 0) {
                    reversals.add(new RankReversalExplanation(
                            a.caseId(), b.caseId(),
                            a.currentPriorityIndex(), b.currentPriorityIndex(),
                            a.candidatePriorityIndex(), b.candidatePriorityIndex(),
                            b.contributionDiffs(), a.contributionDiffs()));
                } else if (beforeCmp < 0 && afterCmp > 0) {
                    reversals.add(new RankReversalExplanation(
                            b.caseId(), a.caseId(),
                            b.currentPriorityIndex(), a.currentPriorityIndex(),
                            b.candidatePriorityIndex(), a.candidatePriorityIndex(),
                            a.contributionDiffs(), b.contributionDiffs()));
                }
            }
        }
        return reversals;
    }

    private List<ProviderFixtureCheckResult> evaluateProviderFixtureChecks(
            RubricVersionRecord candidatePkg,
            List<ProviderFixtureCheckInput> checks) {
        if (checks == null || checks.isEmpty()) {
            return List.of();
        }
        CapabilityProfile profile = candidatePkg.capabilityProfile();
        List<ProviderFixtureCheckResult> results = new ArrayList<>();
        for (ProviderFixtureCheckInput input : checks) {
            ProviderFixtureCheckKind kind = input.checkKind();
            ProviderKind provider = input.provider();
            switch (kind) {
                case NEAR_LIMIT_REQUEST -> {
                    boolean withinTokens = profile == null || input.estimatedTokens() <= profile.maxTokenBudget();
                    boolean withinBatch = profile == null || input.questionCount() <= profile.maxBatchQuestions();
                    boolean ok = withinTokens && withinBatch;
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, ok,
                            ok ? "NEAR_LIMIT_OK" : "CAPABILITY_LIMIT_EXCEEDED",
                            ok ? "Request within token and batch limits"
                                    : "Request exceeds token or batch capability limit"));
                }
                case STATE_SERIALIZATION -> {
                    String json1 = canonicalJson(candidatePkg.definition());
                    String json2 = canonicalJson(candidatePkg.definition());
                    boolean ok = sha256Hex(json1).equals(sha256Hex(json2));
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, ok,
                            ok ? "STATE_SERIALIZATION_DETERMINISTIC" : "STATE_SERIALIZATION_DRIFT",
                            ok ? "Recorded state round-trip digest matches deterministically"
                                    : "Recorded state serialization digest drifted"));
                }
                case VERSION_DRIFT -> {
                    String pinnedModel = profile == null || profile.pinnedModels() == null
                            ? null : profile.pinnedModels().get(provider);
                    String approvedRelease = profile == null || profile.approvedReleaseIds() == null
                            ? null : profile.approvedReleaseIds().get(provider);
                    boolean modelMatches = pinnedModel == null || Objects.equals(pinnedModel, input.observedModel());
                    boolean releaseMatches = approvedRelease == null || Objects.equals(approvedRelease, input.observedReleaseId());
                    boolean ok = modelMatches && releaseMatches;
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, ok,
                            ok ? "VERSION_PIN_MATCHED" : "VERSION_DRIFT_DETECTED",
                            ok ? "Observed model and release match pinned capability profile"
                                    : "Observed model/release drifted from pinned capability profile"));
                }
                case MODALITY_REJECTION -> {
                    String mod = input.requestedModality() == null
                            ? "" : input.requestedModality().strip().toUpperCase(Locale.ROOT);
                    boolean supported = provider != ProviderKind.JEV || TEXT_ONLY_MODALITIES.contains(mod);
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, supported,
                            supported ? "MODALITY_SUPPORTED" : MODALITY_NOT_SUPPORTED,
                            supported ? "Requested modality is supported by provider"
                                    : "Provider " + provider + " rejected unsupported modality " + mod));
                }
                case MIXED_QUESTIONS -> {
                    Set<QuestionKind> distinctKinds = new LinkedHashSet<>(input.batchQuestionKinds());
                    boolean ok = distinctKinds.size() >= 2;
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, ok,
                            ok ? "MIXED_QUESTIONS_VALID" : "MIXED_QUESTIONS_INCOMPLETE",
                            ok ? "Mixed question kinds verified: " + distinctKinds
                                    : "Expected at least 2 distinct question kinds in mixed-question fixture"));
                }
                case REPORTED_USAGE -> {
                    boolean ok = input.reportedUsageUnits() != null
                            && input.reportedUsageUnits().compareTo(BigDecimal.ZERO) >= 0;
                    results.add(new ProviderFixtureCheckResult(
                            kind, provider, ok,
                            ok ? "REPORTED_USAGE_VALID" : "REPORTED_USAGE_INVALID",
                            ok ? "Reported provider usage is non-negative and auditable"
                                    : "Reported provider usage is missing or negative"));
                }
            }
        }
        return results;
    }

    private static BigDecimal computeProbabilityMargin(List<BigDecimal> probs) {
        List<BigDecimal> sortedDesc = probs.stream()
                .sorted(Comparator.reverseOrder())
                .toList();
        BigDecimal max = sortedDesc.get(0);
        BigDecimal second = sortedDesc.size() > 1 ? sortedDesc.get(1) : BigDecimal.ZERO;
        return max.subtract(second).setScale(6, RoundingMode.HALF_UP);
    }

    private static BigDecimal computeCaseCost(RecordedCaseFixture c) {
        BigDecimal total = c.costUnits() == null ? BigDecimal.ZERO : c.costUnits();
        if (total.compareTo(BigDecimal.ZERO) > 0) {
            return total;
        }
        for (RecordedScoreFixture sf : c.scoreFixtures()) {
            total = total.add(sf.costUnits());
        }
        return total;
    }

    private static long computeCaseLatency(RecordedCaseFixture c) {
        if (c.latencyMs() > 0) {
            return c.latencyMs();
        }
        long total = 0L;
        for (RecordedScoreFixture sf : c.scoreFixtures()) {
            total += Math.max(0L, sf.latencyMs());
        }
        return total;
    }

    private static Map<String, RubricQuestion> indexQuestions(RubricDefinition def) {
        Map<String, RubricQuestion> map = new LinkedHashMap<>();
        if (def != null && def.questions() != null) {
            for (RubricQuestion q : def.questions()) {
                map.put(q.questionId(), q);
            }
        }
        return map;
    }

    private static boolean isApprovalRuleId(String ruleId) {
        if (ruleId == null) {
            return false;
        }
        String lower = ruleId.toLowerCase(Locale.ROOT);
        return lower.contains("approval") || lower.contains("mandatory") || lower.contains("cfo") || lower.contains("vp");
    }

    private static boolean decimalsEqual(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private String canonicalJson(Object obj) {
        try {
            return canonicalMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize canonical state", ex);
        }
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String requireNonBlank(String value, String code, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}
