package com.opencrm.product.modelversion;

import java.util.List;

/**
 * CreateModelVersion (DRG-314 P1b/P2 to P5). Everything is supplied by the artefact owner: BC-18 never sees the
 * content, only its hash, a label and the structured change set.
 *
 * @param ownerVersionRef the owner's own version id or number for the artefact
 * @param contentHash     {@code sha256:<64 lowercase hex>} over the artefact's canonical JSON
 * @param versionTag      owner label, unique per tenant and artefact, {@code [A-Za-z0-9._-]{1,64}}
 * @param changeSet       items added, changed or removed since the previous version; empty only for the first
 * @param changeSummary   optional free-text summary
 */
public record RecordModelVersionCommand(
        ArtefactType artefactType,
        String artefactKey,
        String ownerVersionRef,
        String contentHash,
        String versionTag,
        List<ChangeItem> changeSet,
        String changeSummary) {
}
