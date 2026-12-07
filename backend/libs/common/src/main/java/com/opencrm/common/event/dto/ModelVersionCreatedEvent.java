package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Event published when a ModelVersion is created (DRG-314 / BC-18-01: CreateModelVersion). A ModelVersion
 * references an artefact owned elsewhere (catalog, rule set, pricing procedure, policy); it never copies content.
 * Topic: cpq.model-version.created
 * Publisher: product-service (interim BC-18 host, ADR-040)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ModelVersionCreatedEvent {
    /** The ModelVersion id (model_versions.uuid). */
    private String versionId;
    private String tenantId;
    /** CATALOG, RULE_SET, PRICING_PROCEDURE or POLICY. */
    private String artefactType;
    private String artefactKey;
    /** The owner's own version id or number for the artefact. */
    private String ownerVersionRef;
    /** {@code sha256:<64 hex>} over the canonical content, supplied by the artefact owner. */
    private String contentHash;
    private String versionTag;
    /** Number of entries in the version's change set. */
    private int changeCount;
    private String createdBy;
    private Instant createdAt;
}
