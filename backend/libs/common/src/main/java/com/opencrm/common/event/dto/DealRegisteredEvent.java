package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * DRG-498 / BC-16-03. Published when a channel partner registers a deal against a customer account.
 * Topic: {@code cpq.crm.deal.registered}.
 *
 * <p>Staged as {@code Status.RESERVED} in Wave 35 ({@code DEC-032}) and promoted to {@code Status.PUBLISHED} in
 * Wave 36 alongside {@code crm-service}'s single outbox emitter. Ignores unknown JSON properties for forward
 * compatibility and omits null optional fields on the wire.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DealRegisteredEvent(
        UUID registrationId,
        String tenantId,
        Long accountId,
        String partnerId,
        String dealName,
        BigDecimal estimatedAmount,
        String currencyCode,
        boolean conflictFlagged,
        String registeredBy,
        Instant registeredAt) {
}
