package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Event published when a line is added to a quote (DRG-448 / BC-05-02: AddLine).
 * Topic: {@code cpq.quote.line.added}.
 *
 * <p>Written to the outbox in the same transaction as the new line, by quote-service's single emission point
 * ({@code QuoteLineItemService.addLineItem}). {@link #lineNumber} is the line's stable number on its quote: assigned
 * once, never reused or renumbered, and carried unchanged into a revision copy. {@link #configurationHash} is the
 * frozen configuration the line references (DRG-428), absent for a line that has none.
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
public class QuoteLineAddedEvent {

    public static final String EVENT_TYPE = "QuoteLineAdded";
    public static final int EVENT_VERSION = 1;

    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;

    private String quoteId;
    private String quoteUuid;
    private String quoteNumber;

    /** The quote's stored tenant ({@code quotes.tenant_id}); never the caller's. Omitted when the quote has none. */
    private String tenantId;

    private String lineItemId;
    private String lineItemUuid;
    private Integer lineNumber;

    /** Lowercase-hex SHA-256 ConfigurationHash of the frozen configuration; omitted for an unconfigured line. */
    private String configurationHash;

    private String productExternalId;
    private Integer quantity;
}
