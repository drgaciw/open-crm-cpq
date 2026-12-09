package com.opencrm.contract.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.contract.domain.SubscriptionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SubscriptionDto {

    private Long id;
    private String uuid;
    private UUID contractId;
    private String subscriptionNumber;
    private String customerId;
    private String quoteId;
    private SubscriptionStatus status;
    private String planName;
    private LocalDate startDate;
    private LocalDate endDate;
    private LocalDate renewalDate;
    private BigDecimal mrr;
    private BigDecimal arr;
    private String currencyCode;
    private String usageBand;
    private String erpSyncStatus;
    private String erpSubscriptionId;
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;
    private Long version;

    /*
     * DRG-469 AC-2. Filled only by the single-subscription read (GET /api/v1/subscriptions/{id}).
     * List endpoints leave these null, so NON_NULL keeps them out of list JSON.
     */

    /** Whole months from startDate to endDate (start + N months - 1 day); null when not a whole number. */
    private Integer termMonths;
    /** Accepted lines from stored rate periods; empty when the subscription has none. */
    private List<SubscriptionLineDto> lines;
    /** Same payload as GET /api/v1/subscriptions/{id}/ramp-schedule; null for a flat subscription. */
    private RampScheduleDto rampSchedule;
}
