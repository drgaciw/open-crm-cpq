package com.opencrm.ai.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.EvaluationRunAuditRow;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.NoulResponse;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionInput;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import com.opencrm.ai.decision.DecisionModels.ValidationError;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-1070 (BC-00-09, N2.1..N2.4) &amp; DRG-1071 orchestration service:
 * <ul>
 *   <li>N2.1: validates returned legend, level ordering, and observed model ID against signed rubric package.</li>
 *   <li>N2.2: rejects unknown keys, invalid probability sums, unoffered options, and score/distribution mismatch
 *       with {@code INVALID} and sanitized diagnostics (zero raw PII; never silently repairs).</li>
 *   <li>N2.3: never switches to an unapproved provider on failure -> {@code UNAVAILABLE} with exact attempt/cost count.</li>
 *   <li>N2.4: enforces single-scope batching and question/token budgets per question ID before invoking adapters.</li>
 * </ul>
 */
@Service
public class DecisionEvaluationService {

    public static final String MODEL_SUBSTITUTION_REJECTED = "MODEL_SUBSTITUTION_REJECTED";
    public static final String LEVEL_ORDER_MISMATCH = "LEVEL_ORDER_MISMATCH";
    public static final String UNKNOWN_QUESTION_KEY = "UNKNOWN_QUESTION_KEY";
    public static final String INVALID_PROBABILITY_SUM = "INVALID_PROBABILITY_SUM";
    public static final String UNOFFERED_OPTION = "UNOFFERED_OPTION";
    public static final String SCORE_DISTRIBUTION_MISMATCH = "SCORE_DISTRIBUTION_MISMATCH";
    public static final String EVALUATOR_UNAVAILABLE = "EVALUATOR_UNAVAILABLE";
    public static final String CROSS_SCOPE_BATCH_FORBIDDEN = "CROSS_SCOPE_BATCH_FORBIDDEN";
    public static final String BATCH_BUDGET_EXCEEDED = "BATCH_BUDGET_EXCEEDED";
    public static final String RELEASE_IDENTITY_MISMATCH = "RELEASE_IDENTITY_MISMATCH";

    private static final BigDecimal PROBABILITY_TOLERANCE = new BigDecimal("0.0001");
    private static final BigDecimal SCORE_TOLERANCE = new BigDecimal("0.05");

    private final DecisionRubricRepository repository;
    private final DecisionScoringEngine scoringEngine;
    private final Map<ProviderKind, DecisionEvaluatorAdapter> adapters;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, DecisionEvaluationResult> evaluationCache = new ConcurrentHashMap<>();

    @Autowired
    public DecisionEvaluationService(
            DecisionRubricRepository repository,
            DecisionScoringEngine scoringEngine,
            List<DecisionEvaluatorAdapter> adapterList) {
        this(repository, scoringEngine, adapterList, Clock.systemUTC());
    }

    DecisionEvaluationService(
            DecisionRubricRepository repository,
            DecisionScoringEngine scoringEngine,
            List<DecisionEvaluatorAdapter> adapterList,
            Clock clock) {
        this.repository = repository;
        this.scoringEngine = scoringEngine;
        this.adapters = new EnumMap<>(ProviderKind.class);
        if (adapterList != null) {
            for (DecisionEvaluatorAdapter adapter : adapterList) {
                this.adapters.put(adapter.provider(), adapter);
            }
        }
        this.clock = clock;
        this.objectMapper = new ObjectMapper();
    }

    @Transactional
    public DecisionEvaluationResult evaluate(String tenantId, DecisionEvaluationRequest request) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, DecisionRubricService.TENANT_REQUIRED);
        }
        if (request == null || request.rubricVersionId() == null) {
            throw new BusinessException("rubricVersionId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "EVALUATION_REQUEST_INVALID");
        }
        String tenant = tenantId.strip();
        RubricVersionRecord rubric = repository.findById(tenant, request.rubricVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", request.rubricVersionId().toString()));

        // N2.4: batching & scope budget guard before calling any evaluator adapter
        validateBatchScopeAndBudget(rubric, request);

        List<ProviderKind> permittedOrdered = rubric.capabilityProfile().permittedProviders().stream().toList();
        int attempts = 0;
        BigDecimal totalCost = BigDecimal.ZERO;
        RawEvaluationPayload raw = null;
        ProviderKind selectedProvider = null;
        String requestedModel = null;
        List<String> failureDiagnostics = new ArrayList<>();

        for (ProviderKind provider : permittedOrdered) {
            DecisionEvaluatorAdapter adapter = adapters.get(provider);
            if (adapter == null) {
                failureDiagnostics.add("provider=" + provider + ":ADAPTER_UNREGISTERED");
                continue;
            }
            selectedProvider = provider;
            requestedModel = rubric.capabilityProfile().pinnedModels() == null
                    ? provider.name()
                    : rubric.capabilityProfile().pinnedModels().getOrDefault(provider, provider.name());
            attempts++;
            try {
                raw = adapter.evaluate(rubric, request);
                if (raw != null && raw.costUnits() != null) {
                    totalCost = totalCost.add(raw.costUnits());
                }
                break;
            } catch (RuntimeException ex) {
                // Record attempt strictly once; never silently switch to an unapproved provider (N2.3).
                failureDiagnostics.add("provider=" + provider + ":ATTEMPT_FAILED");
            }
        }

        Instant now = clock.instant();
        UUID runId = UUID.randomUUID();
        List<String> criteriaOrder = rubric.definition().questions().stream()
                .map(RubricQuestion::questionId).toList();

        String approvedReleaseId = selectedProvider == null || rubric.capabilityProfile().approvedReleaseIds() == null
                ? null
                : blankToNull(rubric.capabilityProfile().approvedReleaseIds().get(selectedProvider));

        if (raw == null) {
            DecisionEvaluationResult unavailable = new DecisionEvaluationResult(
                    runId, tenant, rubric.id(), selectedProvider,
                    requestedModel == null ? "NONE" : requestedModel, null,
                    EvaluationStatus.UNAVAILABLE, EVALUATOR_UNAVAILABLE,
                    null, List.of(), List.of(), List.of(),
                    false, List.of(), ConfidenceSemantics.NONE,
                    List.copyOf(failureDiagnostics),
                    request.correlationId(), null, totalCost, attempts, now,
                    requestedModel == null ? "NONE" : requestedModel, null,
                    approvedReleaseId, null, false, null);
            recordAuditRun(unavailable, criteriaOrder, null, null, null, null);
            return unavailable;
        }

        // A3.4: Only record a directly observed release ID; NEVER label an inferred release as observed.
        String observedReleaseId = raw.releaseObservedDirectly() ? blankToNull(raw.observedReleaseId()) : null;
        String requestedModelId = requestedModel;
        String returnedModelId = raw.observedModel();

        // A3.4: Release-identity drift quarantine when selector matches (e.g. typesafe/jev) but release drifted.
        if (approvedReleaseId != null && observedReleaseId != null && !approvedReleaseId.equals(observedReleaseId)) {
            invalidateCacheForRubric(tenant, rubric.id());
            DecisionEvaluationResult quarantined = new DecisionEvaluationResult(
                    runId, tenant, rubric.id(), raw.provider(),
                    requestedModel, raw.observedModel(),
                    EvaluationStatus.INVALID, RELEASE_IDENTITY_MISMATCH,
                    null, List.of(), List.of(), List.of(),
                    false, List.of(), ConfidenceSemantics.NONE,
                    List.of(RELEASE_IDENTITY_MISMATCH + ":approved=" + approvedReleaseId + ",observed=" + observedReleaseId),
                    request.correlationId(), raw.providerResponseId(), totalCost, attempts, now,
                    requestedModelId, returnedModelId, approvedReleaseId, observedReleaseId,
                    true, RELEASE_IDENTITY_MISMATCH);
            recordAuditRun(quarantined, criteriaOrder, raw, null, null, null);
            return quarantined;
        }

        // N2.1 & N2.2: strict signed-package & payload validation (zero silent repair, zero PII echo)
        List<String> invalidDiagnostics = validateRawPayload(rubric, requestedModel, raw);
        if (!invalidDiagnostics.isEmpty()) {
            String primaryCode = invalidDiagnostics.get(0).contains(MODEL_SUBSTITUTION_REJECTED)
                    ? MODEL_SUBSTITUTION_REJECTED
                    : invalidDiagnostics.get(0).contains(LEVEL_ORDER_MISMATCH)
                            ? LEVEL_ORDER_MISMATCH
                            : "INVALID_EVALUATOR_RESPONSE";
            DecisionEvaluationResult invalid = new DecisionEvaluationResult(
                    runId, tenant, rubric.id(), raw.provider(),
                    requestedModel, raw.observedModel(),
                    EvaluationStatus.INVALID, primaryCode,
                    null, List.of(), List.of(), List.of(),
                    false, List.of(), ConfidenceSemantics.NONE,
                    List.copyOf(invalidDiagnostics),
                    request.correlationId(), raw.providerResponseId(), totalCost, attempts, now,
                    requestedModelId, returnedModelId, approvedReleaseId, observedReleaseId,
                    false, null);
            recordAuditRun(invalid, criteriaOrder, null, null, null, null);
            return invalid;
        }

        // DRG-1071 N3.1..N3.5: deterministic scoring, mandatory controls, abstention, and separate certainty fields
        DecisionScoringEngine.ScoringOutcome scored = scoringEngine.score(
                raw.provider(),
                rubric.definition(),
                raw.scoreResponses(),
                raw.noulResponses(),
                raw.choiceResponses(),
                request.mandatoryControls());

        DecisionEvaluationResult result = new DecisionEvaluationResult(
                runId, tenant, rubric.id(), raw.provider(),
                requestedModel, raw.observedModel(),
                scored.status(), scored.reasonCode(),
                scored.weightedPriorityIndex(),
                scored.contributions(),
                scored.noulAssessments(),
                scored.choiceAssessments(),
                scored.blockedByMandatoryControl(),
                scored.failedMandatoryControls(),
                scored.confidenceSemantics(),
                List.of(),
                request.correlationId(), raw.providerResponseId(), totalCost, attempts, now,
                requestedModelId, returnedModelId, approvedReleaseId, observedReleaseId,
                false, null);

        BigDecimal pYes = scored.noulAssessments().isEmpty() ? null : scored.noulAssessments().get(0).probabilityOfYes();
        BigDecimal provConf = scored.noulAssessments().isEmpty() ? null : scored.noulAssessments().get(0).providerConfidence();
        BigDecimal derivedCert = scored.noulAssessments().isEmpty() ? null : scored.noulAssessments().get(0).derivedCertainty();
        recordAuditRun(result, criteriaOrder, raw, pYes, provConf, derivedCert);
        if (result.cacheReusable() && request.scopeId() != null && !request.scopeId().isBlank()) {
            evaluationCache.put(cacheKey(tenant, rubric.id(), request.scopeId()), result);
        }
        return result;
    }

    /**
     * A3.4: Returns a tenant-scoped cached evaluation result only when reusable (never quarantined).
     */
    public Optional<DecisionEvaluationResult> getCachedReusableResult(
            String tenantId, UUID rubricVersionId, String scopeId) {
        if (tenantId == null || tenantId.isBlank() || rubricVersionId == null
                || scopeId == null || scopeId.isBlank()) {
            return Optional.empty();
        }
        DecisionEvaluationResult cached = evaluationCache.get(cacheKey(tenantId.strip(), rubricVersionId, scopeId));
        return cached != null && cached.cacheReusable() ? Optional.of(cached) : Optional.empty();
    }

    private void invalidateCacheForRubric(String tenantId, UUID rubricVersionId) {
        String prefix = tenantId + "|" + rubricVersionId + "|";
        evaluationCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private static String cacheKey(String tenantId, UUID rubricVersionId, String scopeId) {
        return tenantId + "|" + rubricVersionId + "|" + scopeId.strip();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void validateBatchScopeAndBudget(RubricVersionRecord rubric, DecisionEvaluationRequest request) {
        List<QuestionInput> inputs = request.questions() == null ? List.of() : request.questions();
        List<ValidationError> errors = new ArrayList<>();
        String requestScope = request.scopeId();
        int maxQuestions = rubric.capabilityProfile().maxBatchQuestions();
        int maxTokens = rubric.capabilityProfile().maxTokenBudget();

        if (maxQuestions > 0 && inputs.size() > maxQuestions) {
            for (int i = maxQuestions; i < inputs.size(); i++) {
                QuestionInput q = inputs.get(i);
                errors.add(new ValidationError("questions[" + i + "]", q.questionId(), BATCH_BUDGET_EXCEEDED,
                        "Question exceeds maxBatchQuestions=" + maxQuestions));
            }
        }

        int cumulativeTokens = 0;
        for (int i = 0; i < inputs.size(); i++) {
            QuestionInput q = inputs.get(i);
            if (requestScope != null && !requestScope.isBlank()
                    && q.scopeId() != null && !q.scopeId().isBlank()
                    && !requestScope.equals(q.scopeId())) {
                errors.add(new ValidationError("questions[" + i + "].scopeId", q.questionId(),
                        CROSS_SCOPE_BATCH_FORBIDDEN,
                        "Cross-scope batching forbidden for question " + q.questionId()));
            }
            cumulativeTokens += Math.max(0, q.estimatedTokens());
            if (maxTokens > 0 && cumulativeTokens > maxTokens) {
                errors.add(new ValidationError("questions[" + i + "].estimatedTokens", q.questionId(),
                        BATCH_BUDGET_EXCEEDED,
                        "Cumulative token budget " + cumulativeTokens + " exceeds maxTokenBudget=" + maxTokens));
            }
        }

        if (!errors.isEmpty()) {
            boolean crossScope = errors.stream().anyMatch(e -> CROSS_SCOPE_BATCH_FORBIDDEN.equals(e.constraint()));
            throw new DecisionValidationException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    crossScope ? CROSS_SCOPE_BATCH_FORBIDDEN : BATCH_BUDGET_EXCEEDED,
                    "Batching/scope constraint violated",
                    errors);
        }
    }

    private List<String> validateRawPayload(RubricVersionRecord rubric, String expectedModel, RawEvaluationPayload raw) {
        List<String> diagnostics = new ArrayList<>();
        if (expectedModel != null && !expectedModel.isBlank()
                && (raw.observedModel() == null || !expectedModel.equals(raw.observedModel().strip()))) {
            diagnostics.add(MODEL_SUBSTITUTION_REJECTED + ":expected=" + expectedModel + ",observed=" + raw.observedModel());
        }

        Map<String, RubricQuestion> questionsById = new LinkedHashMap<>();
        for (RubricQuestion q : rubric.definition().questions()) {
            questionsById.put(q.questionId(), q);
        }

        if (raw.scoreResponses() != null) {
            for (ScoreResponse sr : raw.scoreResponses()) {
                RubricQuestion q = questionsById.get(sr.questionId());
                if (q == null || q.kind() != QuestionKind.SCORE) {
                    diagnostics.add(UNKNOWN_QUESTION_KEY + ":questionId=" + sr.questionId());
                    continue;
                }
                List<String> expectedOrder = q.levels().stream().map(RubricLevel::anchorId).toList();
                if (!expectedOrder.equals(sr.returnedLevelOrder())) {
                    diagnostics.add(LEVEL_ORDER_MISMATCH + ":questionId=" + sr.questionId());
                    continue;
                }
                List<BigDecimal> probs = sr.levelProbabilities();
                if (probs == null || probs.size() != expectedOrder.size()) {
                    diagnostics.add(INVALID_PROBABILITY_SUM + ":questionId=" + sr.questionId() + ":size_mismatch");
                    continue;
                }
                BigDecimal sum = sumProbabilities(probs);
                if (sum == null || sum.subtract(BigDecimal.ONE).abs().compareTo(PROBABILITY_TOLERANCE) > 0) {
                    diagnostics.add(INVALID_PROBABILITY_SUM + ":questionId=" + sr.questionId() + ":sum=" + sum);
                    continue;
                }
                if (sr.reportedScore() != null) {
                    BigDecimal expectedScore = scoringEngine.computeOrderedScore(probs);
                    if (sr.reportedScore().subtract(expectedScore).abs().compareTo(SCORE_TOLERANCE) > 0) {
                        diagnostics.add(SCORE_DISTRIBUTION_MISMATCH + ":questionId=" + sr.questionId()
                                + ":expected=" + expectedScore + ",reported=" + sr.reportedScore());
                    }
                }
            }
        }

        if (raw.choiceResponses() != null) {
            for (ChoiceResponse cr : raw.choiceResponses()) {
                RubricQuestion q = questionsById.get(cr.questionId());
                if (q == null || q.kind() != QuestionKind.CHOICE) {
                    diagnostics.add(UNKNOWN_QUESTION_KEY + ":questionId=" + cr.questionId());
                    continue;
                }
                Set<String> offered = new HashSet<>(q.options());
                if (cr.selectedOption() == null || !offered.contains(cr.selectedOption())) {
                    diagnostics.add(UNOFFERED_OPTION + ":questionId=" + cr.questionId());
                }
                Map<String, BigDecimal> probs = cr.optionProbabilities();
                if (probs == null || probs.isEmpty()) {
                    diagnostics.add(INVALID_PROBABILITY_SUM + ":questionId=" + cr.questionId() + ":empty");
                    continue;
                }
                for (String key : probs.keySet()) {
                    if (!offered.contains(key)) {
                        diagnostics.add(UNOFFERED_OPTION + ":questionId=" + cr.questionId());
                    }
                }
                BigDecimal sum = sumProbabilities(new ArrayList<>(probs.values()));
                if (sum == null || sum.subtract(BigDecimal.ONE).abs().compareTo(PROBABILITY_TOLERANCE) > 0) {
                    diagnostics.add(INVALID_PROBABILITY_SUM + ":questionId=" + cr.questionId() + ":sum=" + sum);
                }
            }
        }

        if (raw.noulResponses() != null) {
            for (NoulResponse nr : raw.noulResponses()) {
                RubricQuestion q = questionsById.get(nr.questionId());
                if (q == null || q.kind() != QuestionKind.NOUL) {
                    diagnostics.add(UNKNOWN_QUESTION_KEY + ":questionId=" + nr.questionId());
                    continue;
                }
                if (nr.probabilityOfYes() == null
                        || nr.probabilityOfYes().compareTo(BigDecimal.ZERO) < 0
                        || nr.probabilityOfYes().compareTo(BigDecimal.ONE) > 0) {
                    diagnostics.add(INVALID_PROBABILITY_SUM + ":questionId=" + nr.questionId());
                }
            }
        }

        return diagnostics;
    }

    private static BigDecimal sumProbabilities(List<BigDecimal> probs) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal p : probs) {
            if (p == null || p.compareTo(BigDecimal.ZERO) < 0 || p.compareTo(BigDecimal.ONE) > 0) {
                return null;
            }
            sum = sum.add(p);
        }
        return sum;
    }

    private void recordAuditRun(
            DecisionEvaluationResult result,
            List<String> criteriaOrder,
            RawEvaluationPayload raw,
            BigDecimal probabilityOfYes,
            BigDecimal providerConfidence,
            BigDecimal derivedCertainty) {
        String distributionJson = null;
        if (raw != null) {
            Map<String, Object> dist = new LinkedHashMap<>();
            if (raw.scoreResponses() != null && !raw.scoreResponses().isEmpty()) {
                dist.put("scores", raw.scoreResponses());
            }
            if (raw.choiceResponses() != null && !raw.choiceResponses().isEmpty()) {
                dist.put("choices", raw.choiceResponses());
            }
            if (raw.noulResponses() != null && !raw.noulResponses().isEmpty()) {
                dist.put("nouls", raw.noulResponses());
            }
            distributionJson = toJson(dist);
        }
        repository.appendEvaluationRun(new EvaluationRunAuditRow(
                result.runId(),
                result.tenantId(),
                result.rubricVersionId(),
                result.provider() == null ? "NONE" : result.provider().name(),
                result.requestedModel(),
                result.observedModel(),
                toJson(criteriaOrder),
                distributionJson,
                probabilityOfYes,
                providerConfidence,
                derivedCertainty,
                result.confidenceSemantics(),
                result.status(),
                result.correlationId(),
                result.providerResponseId(),
                result.costUnits(),
                result.attemptCount(),
                result.createdAt(),
                result.requestedModelId(),
                result.returnedModelId(),
                result.approvedReleaseId(),
                result.observedReleaseId(),
                result.releaseQuarantined(),
                result.quarantineReason()));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit JSON", ex);
        }
    }
}
