package com.opencrm.pricing.procedure;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/**
 * An immutable ordered stage list. Rules: LIST_PRICE is first, no stage repeats, and MARGIN_GUIDANCE, when
 * present, is last because it judges the final price. The stages between may be ordered freely.
 */
public record ProcedureDefinition(String procedureKey, int versionNumber, List<ProcedureStageType> stages) {

    public ProcedureDefinition {
        Objects.requireNonNull(procedureKey, "procedureKey");
        validate(stages);
        stages = List.copyOf(stages);
    }

    static void validate(List<ProcedureStageType> stages) {
        if (stages == null || stages.isEmpty() || stages.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("At least one stage is required, and stages must not be null");
        }
        if (stages.getFirst() != ProcedureStageType.LIST_PRICE) {
            throw new IllegalArgumentException("The first stage must be LIST_PRICE");
        }
        if (EnumSet.copyOf(stages).size() != stages.size()) {
            throw new IllegalArgumentException("A stage may appear only once");
        }
        int margin = stages.indexOf(ProcedureStageType.MARGIN_GUIDANCE);
        if (margin >= 0 && margin != stages.size() - 1) {
            throw new IllegalArgumentException("MARGIN_GUIDANCE must be the last stage");
        }
    }
}
