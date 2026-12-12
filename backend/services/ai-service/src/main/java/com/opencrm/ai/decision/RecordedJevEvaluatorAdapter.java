package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.NoulResponse;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic offline recorded fixture adapter for {@code typesafe/jev-1.13} (DRG-1070).
 * Makes ZERO live network calls; Jev reports probabilities without a separate provider confidence field
 * ({@code providerConfidence = null}, so {@link DecisionScoringEngine} labels certainty {@code DERIVED}).
 */
@Component
public class RecordedJevEvaluatorAdapter implements DecisionEvaluatorAdapter {

    public static final String DEFAULT_MODEL = "typesafe/jev-1.13";
    private static final BigDecimal FIXTURE_COST = new BigDecimal("0.001000");

    @Override
    public ProviderKind provider() {
        return ProviderKind.JEV;
    }

    @Override
    public RawEvaluationPayload evaluate(RubricVersionRecord rubric, DecisionEvaluationRequest request) {
        String model = rubric.capabilityProfile().pinnedModels()
                .getOrDefault(ProviderKind.JEV, DEFAULT_MODEL);
        List<ChoiceResponse> choices = new ArrayList<>();
        List<NoulResponse> nouls = new ArrayList<>();
        List<ScoreResponse> scores = new ArrayList<>();
        String responseId = "jev-rec-" + rubric.versionNumber();

        for (RubricQuestion q : rubric.definition().questions()) {
            if (q.kind() == QuestionKind.CHOICE) {
                List<String> opts = q.options();
                Map<String, BigDecimal> probs = new LinkedHashMap<>();
                BigDecimal lead = new BigDecimal("0.70");
                BigDecimal rest = new BigDecimal("0.30")
                        .divide(BigDecimal.valueOf(opts.size() - 1L), 6, RoundingMode.HALF_UP);
                for (int i = 0; i < opts.size(); i++) {
                    probs.put(opts.get(i), i == 0 ? lead : rest);
                }
                choices.add(new ChoiceResponse(q.questionId(), opts.get(0), probs, null, model, responseId, FIXTURE_COST));
            } else if (q.kind() == QuestionKind.NOUL) {
                nouls.add(new NoulResponse(q.questionId(), new BigDecimal("0.20"), null, model, responseId, FIXTURE_COST));
            } else if (q.kind() == QuestionKind.SCORE) {
                List<String> anchors = q.levels().stream().map(RubricLevel::anchorId).toList();
                List<BigDecimal> probs = new ArrayList<>();
                for (int i = 0; i < anchors.size(); i++) {
                    probs.add(i == anchors.size() - 1 ? new BigDecimal("0.80")
                            : i == 0 ? new BigDecimal("0.20") : BigDecimal.ZERO);
                }
                scores.add(new ScoreResponse(q.questionId(), anchors, probs, new BigDecimal("80.00"),
                        null, model, responseId, FIXTURE_COST));
            }
        }
        return new RawEvaluationPayload(ProviderKind.JEV, model, responseId, FIXTURE_COST, choices, nouls, scores);
    }
}
