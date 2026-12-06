package com.opencrm.crm.retention;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * PlaceLegalHold body. {@code recordId} is the record's public UUID. The record is not looked up: CRM records have
 * no tenant yet (ADR-036), so a lookup would reveal records across tenants, and a hold on an id that does not exist
 * blocks nothing.
 */
public record LegalHoldRequest(
        @NotBlank String recordType,
        @NotBlank String recordId,
        @NotBlank @Size(max = 500) String reason) {
}
