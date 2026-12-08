package com.opencrm.contract.surrender;

import com.opencrm.contract.domain.documents.ActionCode;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-574 DTOs for scheduling perpetual licence surrender and confirming entitlement revocation.
 *
 * <p>Caller tenant and actor identity come strictly from the verified JWT token, never request bodies.</p>
 */
public final class LicenceSurrenderDtos {

    private LicenceSurrenderDtos() {
    }

    public record ScheduleSurrenderRequest(
            @NotNull UUID contractId,
            @NotNull UUID documentId,
            @NotNull UUID sourceLineId,
            String actionCode,
            TerminationDisposition terminationDisposition,
            LocalDate entitlementEndDate,
            List<String> convertedFromLineIds
    ) {
    }

    public record ConfirmRevocationRequest(
            Boolean replacementConfirmed,
            String revocationEvidenceRef,
            LocalDate effectiveAt
    ) {
    }

    public record PerpetualLicenceSurrenderDto(
            UUID id,
            UUID tenantId,
            UUID contractId,
            UUID documentId,
            UUID sourceLineId,
            ActionCode actionCode,
            TerminationDisposition terminationDisposition,
            LocalDate entitlementEndDate,
            LocalDate commercialRightsEndDate,
            LocalDate notBefore,
            String convertedFromLineIds,
            SurrenderCommitmentStatus commitmentStatus,
            RevokeScheduleStatus revokeStatus,
            boolean replacementConfirmed,
            String revocationEvidenceRef,
            Instant revokedAt,
            String revokedBy,
            Instant createdAt,
            String createdBy,
            boolean idempotentReplay
    ) {
    }
}
