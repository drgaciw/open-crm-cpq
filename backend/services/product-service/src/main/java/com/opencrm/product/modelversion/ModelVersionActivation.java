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

import java.time.Instant;

/**
 * ActivateVersion history (DRG-314 P6). Insert-only: the version live for an artefact in an environment is the
 * newest row, so earlier rows stay as history for DRG-316 (rollback) and DRG-317 (history) to read.
 */
@Entity
@Table(name = "model_version_activations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ModelVersionActivation extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 6391692159855361995L;

    @Column(name = "model_version_id", nullable = false, updatable = false)
    private Long modelVersionId;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "artefact_type", nullable = false, length = 32, updatable = false)
    private ArtefactType artefactType;

    @Column(name = "artefact_key", nullable = false, length = 128, updatable = false)
    private String artefactKey;

    /** Open key, pattern {@code [a-z0-9-]{1,32}}; only {@code production} is seeded until DRG-315. */
    @Column(name = "environment", nullable = false, length = 32, updatable = false)
    private String environment;

    @Column(name = "activated_at", nullable = false, updatable = false)
    private Instant activatedAt;

    @Column(name = "activated_by", length = 100, updatable = false)
    private String activatedBy;
}
