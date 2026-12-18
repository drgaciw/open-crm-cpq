package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.ActorType;
import java.util.UUID;

public record CommandContext(
        UUID tenantId,
        String callerId,
        String idempotencyKey,
        String actorId,
        ActorType actorType,
        String actorRole,
        String correlationId) {
}

