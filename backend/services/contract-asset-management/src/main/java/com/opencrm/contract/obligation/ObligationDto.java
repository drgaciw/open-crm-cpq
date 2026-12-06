package com.opencrm.contract.obligation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ObligationDto(UUID id, UUID contractId, ObligationType type, String title, String description,
                            LocalDate dueDate, ObligationStatus status, Instant createdAt, String createdBy,
                            Instant fulfilledAt, String fulfilledBy) {

    static ObligationDto from(Obligation o) {
        return new ObligationDto(o.getId(), o.getContractId(), o.getType(), o.getTitle(), o.getDescription(),
                o.getDueDate(), o.getStatus(), o.getCreatedAt(), o.getCreatedBy(), o.getFulfilledAt(),
                o.getFulfilledBy());
    }
}
