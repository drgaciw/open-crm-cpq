package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Event published when a quote moves to {@code EXPIRED} (DRG-451 / BC-05-05: ExpireQuote).
 * Topic: {@code cpq.quote.expired}.
 *
 * <p>Written to the outbox in the same transaction as the status change, by quote-service's single emission point
 * ({@code QuoteService}), which both the manual {@code POST /api/v1/quotes/{id}/expire} and the scheduled expiry job
 * use. EXPIRED is terminal, so there is at most one event per quote: {@link #eventId} is a stable name-based UUID of
 * the quote and is also the outbox envelope id, so a consumer's inbox claim dedupes any redelivery.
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
public class QuoteExpiredEvent {

    public static final String EVENT_TYPE = "QuoteExpired";
    public static final int EVENT_VERSION = 1;

    /** Manual expiry through the API. */
    public static final String TRIGGER_MANUAL = "MANUAL";
    /** The scheduled expiry job found the quote past its validity date. */
    public static final String TRIGGER_SCHEDULED = "SCHEDULED";

    private String eventId;
    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;

    private String quoteId;
    private String quoteUuid;
    private String quoteNumber;

    /** The quote's stored tenant ({@code quotes.tenant_id}); never the caller's. Omitted when the quote has none. */
    private String tenantId;

    /** The CRM account the quote is for ({@code Quote.customerExternalId}). */
    private String accountId;

    /** The CRM opportunity the quote was created from, when supplied ({@code Quote.dealExternalId}). */
    private String dealExternalId;

    /** The status the quote left; {@code SENT} in v1. */
    private String previousStatus;

    /** The last day the quote could be accepted, when it has one. */
    private LocalDate validUntil;

    /** {@link #TRIGGER_MANUAL} or {@link #TRIGGER_SCHEDULED}. */
    private String trigger;
}
