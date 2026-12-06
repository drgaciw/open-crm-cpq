package com.opencrm.quote.version;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-450. One version of a quote. {@code current} marks the working version, which is the live quote and is not
 * frozen; its {@code createdAt}, {@code createdBy} and {@code reason} are absent. Lists omit {@code snapshot}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QuoteVersionDto(Long quoteId, int versionNumber, boolean current, String quoteStatus, String reason,
                              Instant createdAt, String createdBy, QuoteSnapshot snapshot) {
}
