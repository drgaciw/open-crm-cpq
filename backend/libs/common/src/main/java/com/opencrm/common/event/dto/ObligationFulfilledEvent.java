package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-463 / BC-07-06. A contractual obligation (SLA or deliverable) was fulfilled.
 * Topic: {@code cpq.contract.obligation.fulfilled}.
 *
 * <p>Carries identifiers and the fulfilment facts only; the obligation's free text stays in
 * contract-asset-management. {@code tenantId} is the obligation's stored tenant. {@code dueDate} is omitted when the
 * obligation has none.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ObligationFulfilledEvent(
        String obligationId,
        String contractId,
        String tenantId,
        String obligationType,
        LocalDate dueDate,
        String fulfilledBy,
        Instant fulfilledAt) {
}
