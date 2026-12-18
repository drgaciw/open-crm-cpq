package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.RevisionCloseStatus;
import java.util.UUID;

public record RevisionView(
        int revisionNo,
        int lifecycleChangeRevision,
        RevisionCloseStatus statusAtClose,
        String contentDigest,
        String inputsSnapshotRef,
        /** The quote version this revision was opened for (the "new" side of the amendment, DRG-461). */
        UUID targetQuoteId) {
}

