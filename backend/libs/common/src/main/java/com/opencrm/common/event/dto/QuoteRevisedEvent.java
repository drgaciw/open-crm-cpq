package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Event published when a quote is revised (DRG-450 / BC-05-04: ReviseQuote).
 * Topic: {@code cpq.quote.revised}.
 *
 * <p>Written to the outbox in the same transaction as the frozen quote version, by quote-service's single emission
 * point ({@code QuoteVersionService.revise}). {@link #revisedVersionNumber} is the version that was frozen and is
 * read-only from now on; {@link #currentVersionNumber} is the working version the quote continues as. The
 * {@link #eventId} is derived from the quote and the frozen number, so one revision has one id.
 *
 * <p>Additive and {@code NON_NULL}: a consumer built against an older copy of this class keeps working when a field
 * is added.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class QuoteRevisedEvent {

    public static final String EVENT_TYPE = "QuoteRevised";
    public static final int EVENT_VERSION = 1;

    private String eventId;
    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;

    private String quoteId;
    private String quoteUuid;
    private String quoteNumber;

    /** The quote's stored tenant ({@code quotes.tenant_id}); never the caller's. Omitted when the quote has none. */
    private String tenantId;

    /** The version number frozen by this revision. Starts at 1. */
    private Integer revisedVersionNumber;

    /** The working version number after the revision: {@code revisedVersionNumber + 1}. */
    private Integer currentVersionNumber;

    /** The quote's status when it was frozen. */
    private String previousStatus;
}
