package com.opencrm.pricing.procedure;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.pricing.waterfall.WaterfallStepType;

import java.math.BigDecimal;

/**
 * One immutable change to the unit price, produced by a stage.
 *
 * @param amount           signed change to the running unit price (the list price itself for the first element)
 * @param runningUnitPrice unit price after this element
 * @param ruleId           source rule or tier, null when the stage has none
 * @param advisory         true for a suggestion that was never applied to any price (DRG-440). A procedure execution
 *                         cannot contain one ({@link WaterfallExecution}). Omitted from JSON when false.
 */
public record PriceElement(
        ProcedureStageType stage,
        WaterfallStepType stepType,
        String description,
        BigDecimal amount,
        BigDecimal runningUnitPrice,
        String ruleId,
        String ruleName,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean advisory) {

    /** An applied change, as every procedure stage produces. */
    public PriceElement(ProcedureStageType stage, WaterfallStepType stepType, String description, BigDecimal amount,
                        BigDecimal runningUnitPrice, String ruleId, String ruleName) {
        this(stage, stepType, description, amount, runningUnitPrice, ruleId, ruleName, false);
    }
}
