package com.opencrm.product.modelversion;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * One label on a ModelVersion (DRG-314 P4). The version's own {@code versionTag} is stored here too, so a single
 * unique index (tenant, artefact, tag) enforces that a label is used by one version only. Insert-only.
 */
@Entity
@Table(name = "model_version_tags")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ModelVersionTag extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -4563231150794748216L;

    @Column(name = "model_version_id", nullable = false, updatable = false)
    private Long modelVersionId;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "artefact_type", nullable = false, length = 32, updatable = false)
    private ArtefactType artefactType;

    @Column(name = "artefact_key", nullable = false, length = 128, updatable = false)
    private String artefactKey;

    @Column(name = "tag", nullable = false, length = 64, updatable = false)
    private String tag;
}
