package com.opencrm.pricing.procedure;

import com.opencrm.pricing.waterfall.WaterfallStepType;

import java.math.BigDecimal;

/**
 * One immutable change to the unit price, produced by a stage.
 *
 * @param amount           signed change to the running unit price (the list price itself for the first element)
 * @param runningUnitPrice unit price after this element
 * @param ruleId           source rule or tier, null when the stage has none
 */
public record PriceElement(
        ProcedureStageType stage,
        WaterfallStepType stepType,
        String description,
        BigDecimal amount,
        BigDecimal runningUnitPrice,
        String ruleId,
        String ruleName) {
}
