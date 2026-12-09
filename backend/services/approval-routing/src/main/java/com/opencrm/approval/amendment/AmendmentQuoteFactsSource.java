package com.opencrm.approval.amendment;

import java.util.Optional;

/**
 * Loads the quote the amendment approval is about. A missing quote is empty.
 * The caller compares {@link AmendmentQuoteFacts#tenantId()} with the token tenant and answers
 * both cases with the same 404.
 */
public interface AmendmentQuoteFactsSource {

    Optional<AmendmentQuoteFacts> find(String quoteId);
}
