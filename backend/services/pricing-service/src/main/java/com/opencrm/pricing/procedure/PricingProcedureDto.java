package com.opencrm.pricing.procedure;

import java.time.Instant;
import java.util.List;

public record PricingProcedureDto(
        Long id,
        String uuid,
        String procedureKey,
        int versionNumber,
        String name,
        List<ProcedureStageType> stages,
        ProcedureStatus status,
        Instant releasedAt) {

    static PricingProcedureDto from(PricingProcedure procedure) {
        return new PricingProcedureDto(procedure.getId(), procedure.getUuid(), procedure.getProcedureKey(),
                procedure.getVersionNumber(), procedure.getName(), List.copyOf(procedure.getStages()),
                procedure.getStatus(), procedure.getReleasedAt());
    }
}
