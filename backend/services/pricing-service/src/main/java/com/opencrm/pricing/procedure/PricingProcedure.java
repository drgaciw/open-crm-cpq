package com.opencrm.pricing.procedure;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.time.Instant;
import java.util.List;

/**
 * One version of a pricing procedure (DRG-432). A version's stages never change after it is defined; a change is a
 * new version. The only transition is DRAFT to RELEASED.
 *
 * <p>{@code versionNumber} is a local integer starting at 1 per key. BC-18 (cross-service configuration/model
 * versioning) is not landed, so it is not a promoted BC-18 revision. It is also not the optimistic-lock column.
 */
@Entity
@Table(name = "pricing_procedures")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class PricingProcedure extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 5579223515232577615L;

    @Column(name = "procedure_key", nullable = false, updatable = false, length = 100)
    private String procedureKey;

    @Column(name = "version_number", nullable = false, updatable = false)
    private int versionNumber;

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    @Convert(converter = StageListConverter.class)
    @Column(name = "stages", nullable = false, updatable = false)
    private List<ProcedureStageType> stages;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ProcedureStatus status;

    @Column(name = "released_at")
    private Instant releasedAt;

    void release(Instant at) {
        this.status = ProcedureStatus.RELEASED;
        this.releasedAt = at;
    }

    public ProcedureDefinition definition() {
        return new ProcedureDefinition(procedureKey, versionNumber, stages);
    }
}
