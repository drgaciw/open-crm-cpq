package com.opencrm.pricing.execution.trace;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * ReplayCalculation report (DRG-311 AC2).
 *
 * @param procedureVersion         the procedure version recorded with the trace
 * @param replayedProcedureVersion the procedure version the replay ran under (today's active rules)
 * @param elementsCompared         how many price elements were compared
 * @param differences              the elements whose recorded and replayed values differ; empty on {@code MATCH}
 */
public record CalculationReplayResult(
        Long auditId,
        String auditUuid,
        Outcome outcome,
        String configHash,
        String priceBookVersion,
        String procedureVersion,
        String replayedProcedureVersion,
        int elementsCompared,
        List<ElementDifference> differences) {

    public CalculationReplayResult {
        differences = differences == null ? List.of() : List.copyOf(differences);
    }

    public enum Outcome { MATCH, MISMATCH }

    /**
     * One price element that differs. {@code element} names it: {@code lineResults[i]}, {@code waterfall.steps[i]},
     * {@code waterfall} (its totals), {@code financialMetrics}, {@code approvalState}, ... A side is null when the
     * element exists on the other side only.
     */
    public record ElementDifference(String element, JsonNode recorded, JsonNode replayed) {
    }
}
