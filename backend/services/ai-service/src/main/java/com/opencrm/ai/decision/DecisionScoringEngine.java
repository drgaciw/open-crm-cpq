package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.ChoiceAssessment;
import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.CriterionContribution;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.MandatoryControlResult;
import com.opencrm.ai.decision.DecisionModels.NoulAssessment;
import com.opencrm.ai.decision.DecisionModels.NoulResponse;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic scoring and abstention engine implementing DRG-1071 (BC-00-10, N3.1..N3.5):
 * <ul>
 *   <li>N3.1: Ordered criterion score {@code 100 * sum(i * p_i) / (K - 1)} and weighted priority index
 *       preserving exact per-criterion component contributions.</li>
 *   <li>N3.2: Missing required criterion or evenly split bimodal opposing extremes -> {@code ABSTAINED}.</li>
 *   <li>N3.3: Mandatory controls stay strictly outside the numeric score.</li>
 *   <li>N3.4: Separate {@code probabilityOfYes}, {@code providerConfidence}, and {@code derivedCertainty}.</li>
 *   <li>N3.5: Exact Choice probability tie (e.g. 0.50/0.50) -> {@code ABSTAINED} preserving provider key as evidence.</li>
 * </ul>
 */
@Component
public class DecisionScoringEngine {

    public static final String MISSING_REQUIRED_CRITERION = "MISSING_REQUIRED_CRITERION";
    public static final String BIMODAL_OPPOSING_EXTREMES = "BIMODAL_OPPOSING_EXTREMES";
    public static final String CHOICE_PROBABILITY_TIE = "CHOICE_PROBABILITY_TIE";
    public static final String BLOCKED_BY_MANDATORY_CONTROL = "BLOCKED_BY_MANDATORY_CONTROL";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal HALF = new BigDecimal("0.50");
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final BigDecimal EXTREME_THRESHOLD = new BigDecimal("0.40");
    private static final BigDecimal MIDDLE_MAX = new BigDecimal("0.20");
    private static final BigDecimal TIE_EPSILON = new BigDecimal("0.000001");

    public record ScoringOutcome(
            EvaluationStatus status,
            String reasonCode,
            BigDecimal weightedPriorityIndex,
            List<CriterionContribution> contributions,
            List<NoulAssessment> noulAssessments,
            List<ChoiceAssessment> choiceAssessments,
            boolean blockedByMandatoryControl,
            List<MandatoryControlResult> failedMandatoryControls,
            ConfidenceSemantics confidenceSemantics) {
    }

    /** N3.1: computes ordered criterion score {@code 100 * sum(index * p_i) / (K - 1)} (0-based index). */
    public BigDecimal computeOrderedScore(List<BigDecimal> probabilities) {
        if (probabilities == null || probabilities.size() < 2) {
            throw new IllegalArgumentException("At least 2 level probabilities are required");
        }
        int kMinusOne = probabilities.size() - 1;
        BigDecimal weightedIndexSum = BigDecimal.ZERO;
        for (int i = 0; i < probabilities.size(); i++) {
            weightedIndexSum = weightedIndexSum.add(probabilities.get(i).multiply(BigDecimal.valueOf(i)));
        }
        return weightedIndexSum.multiply(ONE_HUNDRED)
                .divide(BigDecimal.valueOf(kMinusOne), 4, RoundingMode.HALF_UP);
    }

    /**
     * N3.2: detects evenly split bimodal opposing extremes (e.g. {@code [0.5, 0, 0.5]} where both lowest and
     * highest anchors hold {@code >= 0.40} mass and interior anchors hold {@code <= 0.20}).
     */
    public boolean isBimodalOpposingExtremes(List<BigDecimal> probabilities) {
        if (probabilities == null || probabilities.size() < 3) {
            return false;
        }
        BigDecimal lowest = probabilities.get(0);
        BigDecimal highest = probabilities.get(probabilities.size() - 1);
        BigDecimal interior = BigDecimal.ZERO;
        for (int i = 1; i < probabilities.size() - 1; i++) {
            interior = interior.add(probabilities.get(i));
        }
        return lowest.compareTo(EXTREME_THRESHOLD) >= 0
                && highest.compareTo(EXTREME_THRESHOLD) >= 0
                && interior.compareTo(MIDDLE_MAX) <= 0;
    }

    public ScoringOutcome score(
            ProviderKind provider,
            RubricDefinition definition,
            List<ScoreResponse> scoreResponses,
            List<NoulResponse> noulResponses,
            List<ChoiceResponse> choiceResponses,
            List<MandatoryControlResult> mandatoryControls) {

        Map<String, ScoreResponse> scoresById = new LinkedHashMap<>();
        if (scoreResponses != null) {
            for (ScoreResponse sr : scoreResponses) {
                scoresById.put(sr.questionId(), sr);
            }
        }
        Map<String, NoulResponse> noulsById = new LinkedHashMap<>();
        if (noulResponses != null) {
            for (NoulResponse nr : noulResponses) {
                noulsById.put(nr.questionId(), nr);
            }
        }
        Map<String, ChoiceResponse> choicesById = new LinkedHashMap<>();
        if (choiceResponses != null) {
            for (ChoiceResponse cr : choiceResponses) {
                choicesById.put(cr.questionId(), cr);
            }
        }

        List<MandatoryControlResult> failedControls = mandatoryControls == null
                ? List.of()
                : mandatoryControls.stream().filter(c -> c != null && !c.passed()).toList();
        boolean blockedByControl = !failedControls.isEmpty();

        List<CriterionContribution> contributions = new ArrayList<>();
        List<NoulAssessment> noulAssessments = new ArrayList<>();
        List<ChoiceAssessment> choiceAssessments = new ArrayList<>();

        EvaluationStatus status = EvaluationStatus.EVALUATED;
        String reasonCode = null;
        BigDecimal totalWeighted = BigDecimal.ZERO;
        boolean hasScoreQuestions = false;
        ConfidenceSemantics semantics = ConfidenceSemantics.NONE;

        for (RubricQuestion q : definition.questions()) {
            if (q.kind() == QuestionKind.SCORE) {
                hasScoreQuestions = true;
                ScoreResponse sr = scoresById.get(q.questionId());
                if (sr == null) {
                    if (q.required()) {
                        status = EvaluationStatus.ABSTAINED;
                        reasonCode = firstNonNull(reasonCode, MISSING_REQUIRED_CRITERION);
                    }
                    continue;
                }
                if (sr.providerConfidence() != null) {
                    semantics = ConfidenceSemantics.PROVIDER_REPORTED;
                }
                if (isBimodalOpposingExtremes(sr.levelProbabilities())) {
                    status = EvaluationStatus.ABSTAINED;
                    reasonCode = firstNonNull(reasonCode, BIMODAL_OPPOSING_EXTREMES);
                    continue;
                }
                BigDecimal criterionScore = computeOrderedScore(sr.levelProbabilities());
                BigDecimal weight = q.weight() == null ? BigDecimal.ZERO : q.weight();
                BigDecimal contribution = criterionScore.multiply(weight).setScale(4, RoundingMode.HALF_UP);
                contributions.add(new CriterionContribution(q.questionId(), criterionScore, weight, contribution));
                totalWeighted = totalWeighted.add(contribution);
            } else if (q.kind() == QuestionKind.NOUL) {
                NoulResponse nr = noulsById.get(q.questionId());
                if (nr == null) {
                    if (q.required()) {
                        status = EvaluationStatus.ABSTAINED;
                        reasonCode = firstNonNull(reasonCode, MISSING_REQUIRED_CRITERION);
                    }
                    continue;
                }
                NoulAssessment assessed = assessNoul(provider, nr);
                noulAssessments.add(assessed);
                if (assessed.confidenceSemantics() != ConfidenceSemantics.NONE) {
                    semantics = assessed.confidenceSemantics();
                }
            } else if (q.kind() == QuestionKind.CHOICE) {
                ChoiceResponse cr = choicesById.get(q.questionId());
                if (cr == null) {
                    if (q.required()) {
                        status = EvaluationStatus.ABSTAINED;
                        reasonCode = firstNonNull(reasonCode, MISSING_REQUIRED_CRITERION);
                    }
                    continue;
                }
                if (cr.providerConfidence() != null) {
                    semantics = ConfidenceSemantics.PROVIDER_REPORTED;
                }
                ChoiceAssessment assessed = assessChoice(cr);
                choiceAssessments.add(assessed);
                if (assessed.status() == EvaluationStatus.ABSTAINED) {
                    status = EvaluationStatus.ABSTAINED;
                    reasonCode = firstNonNull(reasonCode, assessed.abstentionReason());
                }
            }
        }

        BigDecimal priorityIndex = (!hasScoreQuestions || status == EvaluationStatus.ABSTAINED)
                ? null
                : totalWeighted.setScale(4, RoundingMode.HALF_UP);

        if (blockedByControl && reasonCode == null) {
            reasonCode = BLOCKED_BY_MANDATORY_CONTROL;
        }

        return new ScoringOutcome(
                status,
                reasonCode,
                priorityIndex,
                List.copyOf(contributions),
                List.copyOf(noulAssessments),
                List.copyOf(choiceAssessments),
                blockedByControl,
                List.copyOf(failedControls),
                semantics);
    }

    /**
     * N3.4: preserves {@code probabilityOfYes}, {@code providerConfidence}, and {@code derivedCertainty}
     * in strictly separate fields. {@code probabilityOfYes = 0.20} is never a positive recommendation.
     */
    public NoulAssessment assessNoul(ProviderKind provider, NoulResponse response) {
        BigDecimal pYes = response.probabilityOfYes().setScale(6, RoundingMode.HALF_UP);
        BigDecimal providerConf = response.providerConfidence() == null
                ? null : response.providerConfidence().setScale(6, RoundingMode.HALF_UP);

        BigDecimal derivedCertainty;
        ConfidenceSemantics semantics;
        if (provider == ProviderKind.JEV || providerConf == null) {
            // |2 * p - 1|: e.g. p = 0.20 -> |0.40 - 1| = 0.60, explicitly labeled DERIVED
            derivedCertainty = pYes.multiply(TWO).subtract(BigDecimal.ONE).abs().setScale(6, RoundingMode.HALF_UP);
            semantics = ConfidenceSemantics.DERIVED;
        } else {
            derivedCertainty = null;
            semantics = ConfidenceSemantics.PROVIDER_REPORTED;
        }

        boolean recommended = pYes.compareTo(HALF) >= 0;
        String outcome = recommended ? "YES" : "NO";
        return new NoulAssessment(
                response.questionId(),
                pYes,
                providerConf,
                derivedCertainty,
                semantics,
                recommended,
                outcome);
    }

    /**
     * N3.5: exact probability tie (e.g. 0.50/0.50) preserves the returned key as evidence only
     * and abstains from recommending either option (alphabetical order never grants priority).
     */
    public ChoiceAssessment assessChoice(ChoiceResponse response) {
        Map<String, BigDecimal> probs = response.optionProbabilities() == null
                ? Map.of() : response.optionProbabilities();
        BigDecimal maxProb = null;
        List<String> topOptions = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> entry : probs.entrySet()) {
            BigDecimal value = entry.getValue();
            if (maxProb == null || value.subtract(maxProb).compareTo(TIE_EPSILON) > 0) {
                maxProb = value;
                topOptions.clear();
                topOptions.add(entry.getKey());
            } else if (value.subtract(maxProb).abs().compareTo(TIE_EPSILON) <= 0) {
                topOptions.add(entry.getKey());
            }
        }

        if (topOptions.size() != 1) {
            return new ChoiceAssessment(
                    response.questionId(),
                    EvaluationStatus.ABSTAINED,
                    null,
                    response.selectedOption(),
                    CHOICE_PROBABILITY_TIE,
                    probs);
        }

        return new ChoiceAssessment(
                response.questionId(),
                EvaluationStatus.EVALUATED,
                topOptions.get(0),
                response.selectedOption(),
                null,
                probs);
    }

    private static String firstNonNull(String existing, String candidate) {
        return existing != null ? existing : candidate;
    }
}
