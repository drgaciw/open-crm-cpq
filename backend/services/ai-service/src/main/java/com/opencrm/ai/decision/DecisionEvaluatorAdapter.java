package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;

/**
 * Provider-neutral decision evaluator adapter contract (DRG-1070 / BC-00-09).
 */
public interface DecisionEvaluatorAdapter {

    ProviderKind provider();

    RawEvaluationPayload evaluate(RubricVersionRecord rubric, DecisionEvaluationRequest request);
}
