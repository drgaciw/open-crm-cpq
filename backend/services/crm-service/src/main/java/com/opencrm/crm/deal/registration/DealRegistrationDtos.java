package com.opencrm.crm.deal.registration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Request and response DTOs for Partner Deal Registration (DRG-498 / BC-16-03).
 */
public final class DealRegistrationDtos {

    private DealRegistrationDtos() {
    }

    public record RegisterDealRequest(
            @NotNull Long accountId,
            @NotBlank @Size(max = 128) String partnerId,
            @NotBlank @Size(max = 255) String dealName,
            @PositiveOrZero BigDecimal estimatedAmount,
            @Size(min = 3, max = 3) String currencyCode
    ) {
    }

    public record ApproveRegistrationRequest(
            String notes
    ) {
    }

    public record RejectRegistrationRequest(
            @NotBlank String notes
    ) {
    }

    public record DealRegistrationResponse(
            UUID id,
            String tenantId,
            Long accountId,
            String partnerId,
            String dealName,
            BigDecimal estimatedAmount,
            String currencyCode,
            DealRegistrationStatus status,
            boolean conflictFlagged,
            List<UUID> conflictingRegistrationIds,
            String registeredBy,
            String approvedBy,
            String decisionNotes,
            Instant registeredAt,
            Instant decidedAt
    ) {
        static DealRegistrationResponse from(DealRegistration entity) {
            return new DealRegistrationResponse(
                    entity.getId(),
                    entity.getTenantId(),
                    entity.getAccountId(),
                    entity.getPartnerId(),
                    entity.getDealName(),
                    entity.getEstimatedAmount(),
                    entity.getCurrencyCode(),
                    entity.getStatus(),
                    entity.isConflictFlagged(),
                    parseConflictIds(entity.getConflictingRegistrationIds()),
                    entity.getRegisteredBy(),
                    entity.getApprovedBy(),
                    entity.getDecisionNotes(),
                    entity.getRegisteredAt(),
                    entity.getDecidedAt());
        }

        private static List<UUID> parseConflictIds(String raw) {
            if (raw == null || raw.isBlank()) {
                return List.of();
            }
            return Arrays.stream(raw.split(","))
                    .map(text -> text.trim())
                    .filter(s -> !s.isEmpty())
                    .map(UUID::fromString)
                    .toList();
        }
    }
}
