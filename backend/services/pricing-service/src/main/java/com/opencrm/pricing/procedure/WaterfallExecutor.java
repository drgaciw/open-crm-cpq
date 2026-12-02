package com.opencrm.pricing.procedure;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Runs a procedure's stages in their defined order over one line.
 *
 * <p>Not yet called by {@code PricingExecutionService}: {@code /execute} keeps its existing calculation.
 */
@Component
public class WaterfallExecutor {

    public WaterfallExecution execute(ProcedureDefinition procedure, LineInputs inputs) {
        Objects.requireNonNull(procedure, "procedure");
        Objects.requireNonNull(inputs, "inputs");
        PricingStage.State state = PricingStage.State.INITIAL;
        List<PriceElement> elements = new ArrayList<>();
        for (ProcedureStageType type : procedure.stages()) {
            PricingStage.Output output = PricingStages.of(type).apply(state, inputs);
            state = output.state();
            elements.addAll(output.elements());
        }
        return new WaterfallExecution(procedure.procedureKey(), procedure.versionNumber(), state.unitPrice(),
                state.unitPrice().multiply(BigDecimal.valueOf(inputs.quantity())), state.margin(), elements);
    }
}
