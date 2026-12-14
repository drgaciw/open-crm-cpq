package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.BusinessCategory;
import java.util.UUID;

public record LineView(
        UUID changeLineRef,
        int revisionNo,
        String productExternalId,
        String pricebookVersion,
        String configurationHash,
        String policyDecisionId,
        BusinessCategory businessCategory,
        /** The accepted line this change line amends (the "old" side, DRG-461); null for added lines. */
        String sourceAcceptedLineUuid) {
}

