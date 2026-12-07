package com.opencrm.product.modelversion;

import java.time.Instant;
import java.util.List;

/** A ModelVersion as returned by the API. {@code tags} includes {@code versionTag} and any later labels. */
public record ModelVersionDto(
        String versionId,
        ArtefactType artefactType,
        String artefactKey,
        String ownerVersionRef,
        String contentHash,
        String versionTag,
        List<String> tags,
        List<ChangeItem> changeSet,
        String changeSummary,
        String createdBy,
        Instant createdAt) {
}
