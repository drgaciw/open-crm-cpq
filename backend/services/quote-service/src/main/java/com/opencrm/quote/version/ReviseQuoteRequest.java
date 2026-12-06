package com.opencrm.quote.version;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** DRG-450. {@code expectedQuoteVersion} is the quote's optimistic version the caller last read. */
public record ReviseQuoteRequest(@NotNull @PositiveOrZero Long expectedQuoteVersion,
                                 @Size(max = 1000) String reason) {
}
