package com.opencrm.ai.decision;

import com.opencrm.ai.decision.OutcomeValidationModels.BusinessOutcome;
import com.opencrm.ai.decision.OutcomeValidationModels.DispositionAndOutcomeSummary;
import com.opencrm.ai.decision.OutcomeValidationModels.EvaluationProvider;
import com.opencrm.ai.decision.OutcomeValidationModels.GroupedMetricsRow;
import com.opencrm.ai.decision.OutcomeValidationModels.GuardrailAuditRecord;
import com.opencrm.ai.decision.OutcomeValidationModels.InputModality;
import com.opencrm.ai.decision.OutcomeValidationModels.MatchedProviderComparisonReport;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeObservation;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationReport;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationRequest;
import com.opencrm.ai.decision.OutcomeValidationModels.ProfileGuardrailAction;
import com.opencrm.ai.decision.OutcomeValidationModels.ProviderMetricSummary;
import com.opencrm.ai.decision.OutcomeValidationModels.ReviewerDisposition;
import com.opencrm.ai.decision.OutcomeValidationModels.SegmentComparisonResult;
import com.opencrm.ai.decision.OutcomeValidationModels.SegmentGuardrail;
import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-1073 (Decision N5: N5.1..N5.4) business outcome validation, matched blinded provider comparison,
 * no-model deterministic baseline retention, critical segment guardrail enforcement, and grouped metrics service.
 */
@Service
public class OutcomeValidationService {

    public static final String NO_MODEL_WINNER = "NO_MODEL_WINNER";
    public static final String MODEL_CANDIDATE_WINS = "MODEL_CANDIDATE_WINS";
    public static final String INSUFFICIENT_MATCHED_DATA = "INSUFFICIENT_MATCHED_DATA";
    public static final String CRITICAL_SEGMENT_GUARDRAIL_BREACHED = "CRITICAL_SEGMENT_GUARDRAIL_BREACHED";
    public static final String RETAIN_BASELINE_NO_IMPROVEMENT = "RETAIN_BASELINE_NO_IMPROVEMENT";
    public static final String PROMOTION_ELIGIBLE = "PROMOTION_ELIGIBLE";

    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_6 = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);

    private final ObjectProvider<DecisionGovernanceRepository> repositoryProvider;
    private final Clock clock;

    @Autowired
    public OutcomeValidationService(ObjectProvider<DecisionGovernanceRepository> repositoryProvider) {
        this(repositoryProvider, Clock.systemUTC());
    }

    OutcomeValidationService(
            ObjectProvider<DecisionGovernanceRepository> repositoryProvider,
            Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.clock = clock;
    }

    /**
     * Evaluates recorded observations against observation-window maturity rules, blinded matched provider
     * equivalence, no-model deterministic baseline retention, critical segment guardrails, and grouped reporting.
     */
    public OutcomeValidationReport validate(
            String tenantId,
            String reviewerId,
            OutcomeValidationRequest request) {
        String tenant = requireNonBlank(tenantId, DecisionRubricService.TENANT_REQUIRED,
                "Verified tenant claim (tid) is required");
        if (request == null) {
            throw new BusinessException("Outcome validation request is required",
                    HttpStatus.BAD_REQUEST, "OUTCOME_VALIDATION_REQUEST_REQUIRED");
        }
        String reviewer = (request.responsibleReviewer() != null && !request.responsibleReviewer().isBlank())
                ? request.responsibleReviewer().strip()
                : requireNonBlank(reviewerId, DecisionRubricService.ACTOR_REQUIRED,
                        "Verified responsible reviewer is required");

        Instant asOf = request.asOf() != null ? request.asOf() : clock.instant();
        List<OutcomeObservation> all = request.observations();

        // N5.1: Separate maturity eligibility, reviewer disposition, and business outcome
        List<OutcomeObservation> mature = new ArrayList<>();
        int pendingMatureCount = 0;
        int acceptedCount = 0;
        int dismissedCount = 0;
        int positiveOutcomeCount = 0;
        int lossCount = 0;

        for (OutcomeObservation obs : all) {
            if (obs.reviewerDisposition() == ReviewerDisposition.ACCEPTED) {
                acceptedCount++;
            } else if (obs.reviewerDisposition() == ReviewerDisposition.DISMISSED) {
                dismissedCount++;
            }

            if (isMature(obs, asOf)) {
                mature.add(obs);
                if (obs.businessOutcome().isPositive()) {
                    positiveOutcomeCount++;
                } else if (obs.businessOutcome().isNegative()) {
                    lossCount++;
                }
            } else {
                pendingMatureCount++;
            }
        }

        BigDecimal maturePositiveRate = mature.isEmpty()
                ? null
                : BigDecimal.valueOf(positiveOutcomeCount)
                        .divide(BigDecimal.valueOf(mature.size()), 4, RoundingMode.HALF_UP);

        DispositionAndOutcomeSummary dispositionSummary = new DispositionAndOutcomeSummary(
                all.size(),
                mature.size(),
                pendingMatureCount,
                acceptedCount,
                dismissedCount,
                positiveOutcomeCount,
                lossCount,
                maturePositiveRate);

        // N5.4 & N5.2: Separate media-backed runs from equivalent non-media matched cohort; check no-model baseline winner
        MatchedProviderComparisonReport providerComparison = compareProviders(mature);

        // N5.3: Evaluate critical segment guardrails on mature non-media observations
        List<OutcomeObservation> nonMediaMature = mature.stream()
                .filter(o -> !o.modality().includesMediaOrDocument())
                .toList();
        boolean hasWinner = MODEL_CANDIDATE_WINS.equals(providerComparison.winnerDecisionCode());
        List<OutcomeObservation> segmentEvidence = hasWinner
                ? matchedWinnerEvidence(nonMediaMature, providerComparison.winner())
                : nonMediaMature;
        List<SegmentComparisonResult> segmentResults = evaluateSegmentGuardrails(
                segmentEvidence, request.segmentGuardrails());

        SegmentComparisonResult firstBreach = segmentResults.stream()
                .filter(SegmentComparisonResult::guardrailBreached)
                .findFirst()
                .orElse(null);

        ProfileGuardrailAction action;
        String reasonCode;
        String breachedSegment = null;
        int breachedSampleSize = 0;

        if (firstBreach != null) {
            action = request.isProfileCurrentlyActive()
                    ? ProfileGuardrailAction.REVERTED
                    : ProfileGuardrailAction.EXPANSION_BLOCKED;
            reasonCode = CRITICAL_SEGMENT_GUARDRAIL_BREACHED;
            breachedSegment = firstBreach.segment();
            breachedSampleSize = firstBreach.sampleSize();
        } else if (NO_MODEL_WINNER.equals(providerComparison.winnerDecisionCode())) {
            action = ProfileGuardrailAction.RETAIN_BASELINE;
            reasonCode = RETAIN_BASELINE_NO_IMPROVEMENT;
        } else if (!hasWinner
                || lacksSegmentEvidence(segmentEvidence, request.segmentGuardrails(), providerComparison.winner())) {
            action = ProfileGuardrailAction.RETAIN_BASELINE;
            reasonCode = INSUFFICIENT_MATCHED_DATA;
        } else {
            action = ProfileGuardrailAction.PROMOTED;
            reasonCode = PROMOTION_ELIGIBLE;
        }

        Map<String, Object> evidence = buildAuditEvidence(
                dispositionSummary, providerComparison, segmentResults, nonMediaMature);

        String profileKey = request.profileKey() == null || request.profileKey().isBlank()
                ? "default-profile" : request.profileKey().strip();
        String candidateVersion = request.candidateVersion() == null || request.candidateVersion().isBlank()
                ? "candidate" : request.candidateVersion().strip();
        String priorPolicyRef = request.priorPolicyReference() == null || request.priorPolicyReference().isBlank()
                ? "unspecified-prior-policy" : request.priorPolicyReference().strip();

        GuardrailAuditRecord audit = new GuardrailAuditRecord(
                UUID.randomUUID(),
                tenant,
                profileKey,
                candidateVersion,
                priorPolicyRef,
                action,
                breachedSegment,
                breachedSampleSize,
                reviewer,
                reasonCode,
                evidence,
                clock.instant());

        DecisionGovernanceRepository repo = repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
        if (repo != null) {
            repo.appendGuardrailAudit(audit);
        }

        // Grouped metrics by route, rubric version, modality, and business question
        List<GroupedMetricsRow> grouped = buildGroupedMetrics(all, asOf);

        return new OutcomeValidationReport(
                tenant,
                profileKey,
                candidateVersion,
                dispositionSummary,
                providerComparison,
                List.copyOf(segmentResults),
                action,
                audit,
                List.copyOf(grouped),
                clock.instant());
    }

    /**
     * N5.1 maturity rule: observation must have a non-PENDING business outcome AND have reached either
     * an explicit {@code maturedAt <= asOf} or elapsed {@code advisedAt + observationWindowDays <= asOf}.
     */
    public static boolean isMature(OutcomeObservation obs, Instant asOf) {
        if (obs == null || obs.businessOutcome() == null || obs.businessOutcome() == BusinessOutcome.PENDING) {
            return false;
        }
        if (obs.maturedAt() != null) {
            return !obs.maturedAt().isAfter(asOf);
        }
        if (obs.advisedAt() == null) {
            return false;
        }
        Instant windowEnd = obs.advisedAt().plus(Duration.ofDays(Math.max(0, obs.observationWindowDays())));
        return !windowEnd.isAfter(asOf);
    }

    private MatchedProviderComparisonReport compareProviders(List<OutcomeObservation> mature) {
        List<OutcomeObservation> mediaRuns = new ArrayList<>();
        List<OutcomeObservation> nonMediaRuns = new ArrayList<>();
        for (OutcomeObservation obs : mature) {
            if (obs.modality().includesMediaOrDocument()) {
                mediaRuns.add(obs);
            } else {
                nonMediaRuns.add(obs);
            }
        }

        // Group non-media mature runs by provider and find blinded matched cases across present providers
        Map<EvaluationProvider, List<OutcomeObservation>> nonMediaByProvider = new EnumMap<>(EvaluationProvider.class);
        for (OutcomeObservation obs : nonMediaRuns) {
            nonMediaByProvider.computeIfAbsent(obs.provider(), k -> new ArrayList<>()).add(obs);
        }

        Set<String> matchedCaseIds = new LinkedHashSet<>();
        if (nonMediaByProvider.size() >= 2) {
            boolean first = true;
            for (List<OutcomeObservation> providerObs : nonMediaByProvider.values()) {
                Set<String> caseIds = new LinkedHashSet<>();
                for (OutcomeObservation obs : providerObs) {
                    caseIds.add(obs.caseId());
                }
                if (first) {
                    matchedCaseIds.addAll(caseIds);
                    first = false;
                } else {
                    matchedCaseIds.retainAll(caseIds);
                }
            }
        } else {
            for (OutcomeObservation obs : nonMediaRuns) {
                matchedCaseIds.add(obs.caseId());
            }
        }

        List<ProviderMetricSummary> matchedMetrics = new ArrayList<>();
        Map<EvaluationProvider, ProviderMetricSummary> matchedByProvider = new EnumMap<>(EvaluationProvider.class);
        for (EvaluationProvider provider : EvaluationProvider.values()) {
            List<OutcomeObservation> providerAll = nonMediaByProvider.get(provider);
            if (providerAll == null || providerAll.isEmpty()) {
                continue;
            }
            List<OutcomeObservation> providerMatched = providerAll.stream()
                    .filter(o -> matchedCaseIds.contains(o.caseId()))
                    .toList();
            if (!providerMatched.isEmpty()) {
                ProviderMetricSummary summary = summarizeProvider(provider, providerMatched);
                matchedMetrics.add(summary);
                matchedByProvider.put(provider, summary);
            }
        }

        // N5.4: Separate media-backed cohort reporting & denominator
        Set<String> mediaCaseIds = new LinkedHashSet<>();
        Map<EvaluationProvider, List<OutcomeObservation>> mediaByProvider = new EnumMap<>(EvaluationProvider.class);
        for (OutcomeObservation obs : mediaRuns) {
            mediaCaseIds.add(obs.caseId());
            mediaByProvider.computeIfAbsent(obs.provider(), k -> new ArrayList<>()).add(obs);
        }
        List<ProviderMetricSummary> mediaMetrics = new ArrayList<>();
        for (Map.Entry<EvaluationProvider, List<OutcomeObservation>> entry : mediaByProvider.entrySet()) {
            mediaMetrics.add(summarizeProvider(entry.getKey(), entry.getValue()));
        }

        List<String> exclusionNotes = new ArrayList<>();
        if (!mediaRuns.isEmpty()) {
            exclusionNotes.add("Excluded " + mediaRuns.size()
                    + " document/media-backed evaluation run(s) across " + mediaCaseIds.size()
                    + " case(s) from matched provider comparison; reported separately with explicit denominator.");
        }

        // N5.2: Determine winner on matched cohort — deterministic baseline wins unless model delivers strict lift
        EvaluationProvider winner = null;
        String winnerCode = INSUFFICIENT_MATCHED_DATA;
        ProviderMetricSummary baseline = matchedByProvider.get(EvaluationProvider.DETERMINISTIC_RULE);
        ProviderMetricSummary bestModel = matchedMetrics.stream()
                .filter(m -> m.provider() != EvaluationProvider.DETERMINISTIC_RULE)
                .max(Comparator.comparing(
                        m -> m.accuracyRate() == null ? BigDecimal.ZERO : m.accuracyRate()))
                .orElse(null);

        if (hasCompleteMatchedEvidence(baseline, matchedCaseIds.size())
                && hasCompleteMatchedEvidence(bestModel, matchedCaseIds.size())
                && matchedWinnerEvidence(nonMediaRuns, bestModel.provider()).size() == 2L * matchedCaseIds.size()) {
            if (bestModel.accuracyRate().compareTo(baseline.accuracyRate()) > 0) {
                winner = bestModel.provider();
                winnerCode = MODEL_CANDIDATE_WINS;
            } else {
                // Identical or lower outcome quality (even with 100% agreement with deterministic rule)
                // retains deterministic baseline so added model cost with zero improvement never wins.
                winner = EvaluationProvider.DETERMINISTIC_RULE;
                winnerCode = NO_MODEL_WINNER;
            }
        }

        boolean requiresEvidenceReview = !mediaRuns.isEmpty() || matchedMetrics.size() >= 2;

        return new MatchedProviderComparisonReport(
                matchedCaseIds.size(),
                mediaCaseIds.size(),
                mediaRuns.size(),
                List.copyOf(matchedMetrics),
                List.copyOf(mediaMetrics),
                winner,
                winnerCode,
                requiresEvidenceReview,
                List.copyOf(exclusionNotes));
    }

    private static boolean hasCompleteMatchedEvidence(ProviderMetricSummary summary, int caseCount) {
        return caseCount > 0 && summary != null && summary.sampleSize() == caseCount
                && summary.evaluatedCount() == caseCount && summary.accuracyRate() != null;
    }

    private static List<OutcomeObservation> matchedWinnerEvidence(
            List<OutcomeObservation> mature, EvaluationProvider candidate) {
        Map<String, List<OutcomeObservation>> byCase = new LinkedHashMap<>();
        Set<EvaluationProvider> providers = new LinkedHashSet<>();
        for (OutcomeObservation observation : mature) {
            providers.add(observation.provider());
            byCase.computeIfAbsent(observation.caseId(), ignored -> new ArrayList<>()).add(observation);
        }
        List<OutcomeObservation> matched = new ArrayList<>();
        for (List<OutcomeObservation> rows : byCase.values()) {
            if (rows.stream().map(OutcomeObservation::provider).distinct().count() != providers.size()) {
                continue;
            }
            var incumbents = rows.stream().filter(row -> row.provider() == EvaluationProvider.DETERMINISTIC_RULE).toList();
            var candidates = rows.stream().filter(row -> row.provider() == candidate).toList();
            if (incumbents.size() != 1 || candidates.size() != 1) {
                continue;
            }
            var incumbent = incumbents.getFirst();
            var contender = candidates.getFirst();
            if (incumbent.businessOutcome() == contender.businessOutcome()
                    && incumbent.segment() != null && !incumbent.segment().isBlank()
                    && incumbent.segment().equalsIgnoreCase(contender.segment())) {
                matched.add(incumbent);
                matched.add(contender);
            }
        }
        return matched;
    }

    private static boolean lacksSegmentEvidence(
            List<OutcomeObservation> mature, List<SegmentGuardrail> guardrails, EvaluationProvider candidate) {
        if (guardrails == null) {
            return false;
        }
        for (SegmentGuardrail guardrail : guardrails) {
            Set<String> incumbentCases = new LinkedHashSet<>();
            Set<String> candidateCases = new LinkedHashSet<>();
            for (OutcomeObservation observation : mature) {
                if (guardrail.segment().equalsIgnoreCase(observation.segment())
                        && observation.modelAdvice() != null && !observation.modelAdvice().abstained()) {
                    if (observation.provider() == EvaluationProvider.DETERMINISTIC_RULE) {
                        incumbentCases.add(observation.caseId());
                    } else if (observation.provider() == candidate) {
                        candidateCases.add(observation.caseId());
                    }
                }
            }
            incumbentCases.retainAll(candidateCases);
            if (incumbentCases.size() < Math.max(1, guardrail.minSampleSize())) {
                return true;
            }
        }
        return false;
    }

    private List<SegmentComparisonResult> evaluateSegmentGuardrails(
            List<OutcomeObservation> nonMediaMature,
            List<SegmentGuardrail> guardrails) {
        if (guardrails == null || guardrails.isEmpty()) {
            return List.of();
        }
        List<SegmentComparisonResult> results = new ArrayList<>();
        for (SegmentGuardrail guardrail : guardrails) {
            List<OutcomeObservation> segObs = nonMediaMature.stream()
                    .filter(o -> guardrail.segment().equalsIgnoreCase(o.segment()))
                    .toList();
            List<OutcomeObservation> baselineObs = segObs.stream()
                    .filter(o -> o.provider() == EvaluationProvider.DETERMINISTIC_RULE)
                    .toList();
            List<OutcomeObservation> candidateObs = segObs.stream()
                    .filter(o -> o.provider() != EvaluationProvider.DETERMINISTIC_RULE)
                    .toList();

            BigDecimal baselineQuality = computeAccuracy(baselineObs);
            BigDecimal candidateQuality = computeAccuracy(candidateObs);
            int sampleSize = candidateObs.size();
            BigDecimal drift = (baselineQuality != null && candidateQuality != null)
                    ? baselineQuality.subtract(candidateQuality).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP)
                    : ZERO_4;

            boolean breached = false;
            String breachReason = null;
            if (sampleSize >= guardrail.minSampleSize() && candidateQuality != null) {
                if (guardrail.minQualityScore() != null
                        && candidateQuality.compareTo(guardrail.minQualityScore()) < 0) {
                    breached = true;
                    breachReason = "SEGMENT_QUALITY_BELOW_FLOOR (" + candidateQuality
                            + " < " + guardrail.minQualityScore() + ")";
                } else if (guardrail.maxDrift() != null && drift.compareTo(guardrail.maxDrift()) > 0) {
                    breached = true;
                    breachReason = "SEGMENT_DRIFT_EXCEEDED (" + drift + " > " + guardrail.maxDrift() + ")";
                }
            }

            results.add(new SegmentComparisonResult(
                    guardrail.segment(),
                    sampleSize,
                    baselineQuality,
                    candidateQuality,
                    drift,
                    breached,
                    breachReason));
        }
        return results;
    }

    private ProviderMetricSummary summarizeProvider(EvaluationProvider provider, List<OutcomeObservation> obsList) {
        int sampleSize = obsList.size();
        int abstentions = 0;
        int evaluated = 0;
        int correct = 0;
        BigDecimal totalCost = BigDecimal.ZERO;
        long totalLatency = 0L;
        BigDecimal brierSum = BigDecimal.ZERO;
        int brierCount = 0;

        for (OutcomeObservation obs : obsList) {
            totalCost = totalCost.add(obs.costUnits());
            totalLatency += Math.max(0L, obs.latencyMs());
            if (obs.modelAdvice().abstained()) {
                abstentions++;
            } else {
                evaluated++;
                boolean actualPositive = obs.businessOutcome().isPositive();
                if (obs.modelAdvice().advisedPositive() == actualPositive) {
                    correct++;
                }
                if (obs.modelAdvice().advisedProbability() != null) {
                    BigDecimal actual = actualPositive ? BigDecimal.ONE : BigDecimal.ZERO;
                    BigDecimal diff = obs.modelAdvice().advisedProbability().subtract(actual);
                    brierSum = brierSum.add(diff.multiply(diff));
                    brierCount++;
                }
            }
        }

        BigDecimal coverage = sampleSize == 0
                ? ZERO_4
                : BigDecimal.valueOf(evaluated).divide(BigDecimal.valueOf(sampleSize), 4, RoundingMode.HALF_UP);
        BigDecimal accuracy = evaluated == 0
                ? null
                : BigDecimal.valueOf(correct).divide(BigDecimal.valueOf(evaluated), 4, RoundingMode.HALF_UP);
        BigDecimal brier = brierCount == 0
                ? null
                : brierSum.divide(BigDecimal.valueOf(brierCount), 6, RoundingMode.HALF_UP);
        BigDecimal avgCost = sampleSize == 0
                ? ZERO_6
                : totalCost.divide(BigDecimal.valueOf(sampleSize), 6, RoundingMode.HALF_UP);
        BigDecimal avgLatency = sampleSize == 0
                ? ZERO_4
                : BigDecimal.valueOf(totalLatency).divide(BigDecimal.valueOf(sampleSize), 2, RoundingMode.HALF_UP);

        return new ProviderMetricSummary(
                provider,
                sampleSize,
                evaluated,
                abstentions,
                coverage,
                accuracy,
                brier,
                totalCost.setScale(6, RoundingMode.HALF_UP),
                avgCost,
                avgLatency);
    }

    private List<GroupedMetricsRow> buildGroupedMetrics(List<OutcomeObservation> all, Instant asOf) {
        record GroupKey(String routeKey, String rubricVersion, InputModality modality, String questionId) {
        }
        Map<GroupKey, List<OutcomeObservation>> grouped = new LinkedHashMap<>();
        for (OutcomeObservation obs : all) {
            GroupKey key = new GroupKey(obs.routeKey(), obs.rubricVersion(), obs.modality(), obs.questionId());
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(obs);
        }

        List<GroupedMetricsRow> rows = new ArrayList<>();
        for (Map.Entry<GroupKey, List<OutcomeObservation>> entry : grouped.entrySet()) {
            GroupKey key = entry.getKey();
            List<OutcomeObservation> items = entry.getValue();
            int total = items.size();
            int matureCount = 0;
            int abstentions = 0;
            BigDecimal totalCost = BigDecimal.ZERO;
            BigDecimal brierSum = BigDecimal.ZERO;
            int brierCount = 0;

            for (OutcomeObservation obs : items) {
                totalCost = totalCost.add(obs.costUnits());
                if (obs.modelAdvice().abstained()) {
                    abstentions++;
                }
                if (isMature(obs, asOf)) {
                    matureCount++;
                    if (!obs.modelAdvice().abstained() && obs.modelAdvice().advisedProbability() != null) {
                        BigDecimal actual = obs.businessOutcome().isPositive() ? BigDecimal.ONE : BigDecimal.ZERO;
                        BigDecimal diff = obs.modelAdvice().advisedProbability().subtract(actual);
                        brierSum = brierSum.add(diff.multiply(diff));
                        brierCount++;
                    }
                }
            }

            BigDecimal coverage = total == 0
                    ? ZERO_4
                    : BigDecimal.valueOf(total - abstentions).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP);
            BigDecimal brier = brierCount == 0
                    ? null
                    : brierSum.divide(BigDecimal.valueOf(brierCount), 6, RoundingMode.HALF_UP);

            rows.add(new GroupedMetricsRow(
                    key.routeKey(),
                    key.rubricVersion(),
                    key.modality(),
                    key.questionId(),
                    total,
                    matureCount,
                    abstentions,
                    coverage,
                    brier,
                    totalCost.setScale(6, RoundingMode.HALF_UP)));
        }
        return rows;
    }

    private static BigDecimal computeAccuracy(List<OutcomeObservation> obsList) {
        int evaluated = 0;
        int correct = 0;
        for (OutcomeObservation obs : obsList) {
            if (obs.modelAdvice().abstained()) {
                continue;
            }
            evaluated++;
            if (obs.modelAdvice().advisedPositive() == obs.businessOutcome().isPositive()) {
                correct++;
            }
        }
        if (evaluated == 0) {
            return null;
        }
        return BigDecimal.valueOf(correct).divide(BigDecimal.valueOf(evaluated), 4, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> buildAuditEvidence(
            DispositionAndOutcomeSummary summary,
            MatchedProviderComparisonReport comparison,
            List<SegmentComparisonResult> segmentResults,
            List<OutcomeObservation> nonMediaMature) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("matureObservationCount", summary.matureObservationCount());
        evidence.put("pendingMatureCount", summary.pendingMatureCount());
        evidence.put("matchedCohortDenominator", comparison.matchedCohortDenominator());
        evidence.put("mediaCohortDenominator", comparison.mediaCohortDenominator());
        evidence.put("winnerDecisionCode", comparison.winnerDecisionCode());

        List<OutcomeObservation> baselineAll = nonMediaMature.stream()
                .filter(o -> o.provider() == EvaluationProvider.DETERMINISTIC_RULE)
                .toList();
        List<OutcomeObservation> candidateAll = nonMediaMature.stream()
                .filter(o -> o.provider() != EvaluationProvider.DETERMINISTIC_RULE)
                .toList();
        evidence.put("overallBaselineQuality", computeAccuracy(baselineAll));
        evidence.put("overallCandidateQuality", computeAccuracy(candidateAll));
        evidence.put("segmentResults", segmentResults);
        return evidence;
    }

    private static String requireNonBlank(String value, String code, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}
