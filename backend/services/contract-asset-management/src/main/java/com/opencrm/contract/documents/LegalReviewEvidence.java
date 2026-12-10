package com.opencrm.contract.documents;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side quote and catalog reads for DRG-594. Callers must not pass a client flag through this port.
 */
public interface LegalReviewEvidence {

    LegalReviewClassifier.QuoteMembership quoteMembership(UUID quoteId);

    LegalReviewClassifier.CatalogProduct catalogProduct(String sku);

    /**
     * Product external id of the live accepted line on that subscription, or {@code null} when it cannot be
     * established. The default fails closed.
     */
    default String sourceProduct(UUID subscriptionId, String acceptedLineUuid) {
        return null;
    }

    /**
     * Server-side header edits detected on persisted CAM records for this amendment document.
     * Any returned header outside {@code {"price", "term"}} requires legal review.
     */
    default Set<String> headerEdits(UUID documentId, UUID contractId, UUID quoteId) {
        return Set.of();
    }

    /**
     * DRG-1007: other identifiers of the persisted quote with this uuid (numeric row id, quote number) that an
     * amendment approval row may carry as {@code quote_id}. The default knows none, so only the uuid itself binds.
     */
    default List<String> quoteIdentifiers(UUID quoteId) {
        return List.of();
    }
}
