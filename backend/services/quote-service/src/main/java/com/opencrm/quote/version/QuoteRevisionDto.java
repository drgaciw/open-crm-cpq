package com.opencrm.quote.version;

/** DRG-450. The outcome of ReviseQuote. {@code quoteVersion} is the quote's new optimistic version. */
public record QuoteRevisionDto(Long quoteId, int revisedVersionNumber, int currentVersionNumber, String quoteStatus,
                               Long quoteVersion) {
}
