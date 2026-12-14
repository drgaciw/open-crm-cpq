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
 * ModelVersion aggregate root (DRG-314 / BC-18-01). Insert-only: V1_15 installs a trigger that rejects every
 * UPDATE and DELETE, so the content hash, tag and change set can never change after creation. It references the
 * artefact (type, key, the owner's own version) and never copies its content.
 */
@Entity
@Table(name = "model_versions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ModelVersion extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 8999491685989925384L;

    /** Entra {@code tid} of the creating caller (interim, as products.tenant_id). Null is its own bucket. */
    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "artefact_type", nullable = false, length = 32, updatable = false)
    private ArtefactType artefactType;

    @Column(name = "artefact_key", nullable = false, length = 128, updatable = false)
    private String artefactKey;

    @Column(name = "owner_version_ref", nullable = false, length = 128, updatable = false)
    private String ownerVersionRef;

    @Column(name = "content_hash", nullable = false, length = 71, updatable = false)
    private String contentHash;

    @Column(name = "version_tag", nullable = false, length = 64, updatable = false)
    private String versionTag;

    /** JSON array of {@code {itemId, change}}. */
    @Column(name = "change_set", nullable = false, columnDefinition = "text", updatable = false)
    private String changeSet;

    @Column(name = "change_summary", columnDefinition = "text", updatable = false)
    private String changeSummary;
}
