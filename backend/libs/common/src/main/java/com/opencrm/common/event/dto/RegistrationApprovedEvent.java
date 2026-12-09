package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * DRG-498 / BC-16-03. Published when a partner deal registration is approved.
 * Topic: {@code cpq.crm.registration.approved}.
 *
 * <p>Staged as {@code Status.RESERVED} in Wave 35 ({@code DEC-032}) and promoted to {@code Status.PUBLISHED} in
 * Wave 36 alongside {@code crm-service}'s single outbox emitter. Ignores unknown JSON properties for forward
 * compatibility and omits null optional fields on the wire.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegistrationApprovedEvent(
        UUID registrationId,
        String tenantId,
        Long accountId,
        String partnerId,
        String approvedBy,
        String notes,
        Instant approvedAt) {
}
