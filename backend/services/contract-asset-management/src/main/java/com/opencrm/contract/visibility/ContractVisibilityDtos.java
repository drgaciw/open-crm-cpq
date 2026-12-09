package com.opencrm.contract.visibility;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DRG-595 DTOs for contract visibility evaluation, ownership side-table management,
 * and same-tenant read-only audit reads.
 */
public final class ContractVisibilityDtos {

    private ContractVisibilityDtos() {
    }

    public record EvaluateVisibilityRequest(
            ContractVisibilityAction action
    ) {
    }

    public record EvaluateVisibilityResponse(
            UUID contractId,
            ContractVisibilityAction action,
            boolean allowed,
            String ownerActorId,
            boolean breakGlassRequired,
            int writes
    ) {
    }

    public record ContractOwnershipDto(
            UUID contractId,
            String ownerActorId,
            Instant updatedAt,
            boolean documentsRevised
    ) {
    }

    public record TransferOwnerRequest(
            String newOwnerId,
            String reason
    ) {
    }

    public record OwnershipAuditEventDto(
            UUID eventId,
            UUID contractId,
            String eventType,
            String previousOwnerId,
            String newOwnerId,
            String performedBy,
            String reason,
            Instant createdAt
    ) {
    }

    public record AuditVisibilityResponse(
            UUID contractId,
            boolean allowed,
            List<UUID> auditEventIds,
            List<OwnershipAuditEventDto> ownershipEvents,
            int writes
    ) {
    }
}
