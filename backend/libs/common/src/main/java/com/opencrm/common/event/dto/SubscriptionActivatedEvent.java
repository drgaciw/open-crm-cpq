package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * DRG-469 / BC-09-01. One subscription moved PENDING to ACTIVE. Emitted once per actual transition, in the same
 * transaction as the status change, by contract-asset-management.
 *
 * <p>{@code eventId} is stable for the subscription and equals the outbox envelope {@code eventId}, so consumers can
 * claim it once in their inbox (ADR-018 D6). Nullable fields are omitted when absent: {@code tenantId} is never
 * fabricated, and a line's {@code contractLineId} is set only when a canonical {@code contract_lines} row exists.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SubscriptionActivatedEvent {

    public static final String EVENT_TYPE = "SubscriptionActivated";
    public static final int EVENT_VERSION = 1;
    public static final String STATUS_ACTIVE = "ACTIVE";
    /** Activated through {@code POST /api/v1/subscriptions/{id}/activate}. */
    public static final String SOURCE_API = "API";
    /** Activated by the ERP sync job after a successful sync. */
    public static final String SOURCE_ERP_SYNC = "ERP_SYNC";

    private String eventId;
    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;
    private String subscriptionUuid;
    private String subscriptionNumber;
    private String tenantId;
    private String customerId;
    private String customerAccountId;
    private String quoteId;
    private String contractId;
    private String status;
    private LocalDate startDate;
    private LocalDate endDate;
    private String activationSource;
    private List<Line> lines;

    /** One activated line. {@code acceptedLineUuid} is the interim line identity (OQ4). */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Line {
        private String acceptedLineUuid;
        private String contractLineId;
    }
}
