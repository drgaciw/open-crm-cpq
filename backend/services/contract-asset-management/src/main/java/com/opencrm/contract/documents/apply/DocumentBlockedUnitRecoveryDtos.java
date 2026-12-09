package com.opencrm.contract.documents.apply;

import java.util.Map;
import java.util.UUID;

/**
 * DRG-627 DTOs and command contracts for S4 blocked-unit recovery dry-run and R1 unchanged retry commit.
 *
 * <p>HTTP request payloads never carry tenant or caller identity; both come strictly from the verified JWT token.</p>
 */
public final class DocumentBlockedUnitRecoveryDtos {

    private DocumentBlockedUnitRecoveryDtos() {
    }

    /** Recovery taxonomy per DRG-627 OQ1 Option A (R2 rebase is not offered on executed documents). */
    public enum RecoveryClass {
        R1_UNCHANGED_RETRY,
        R3_CORRECTING_AMENDMENT
    }

    /** Outcome of a recovery commit invocation. */
    public enum RecoveryOutcome {
        APPLIED,
        REPLAYED,
        HELD,
        REFUSED
    }

    /** Optional HTTP body for recovery dry-run and commit endpoints. */
    public record RecoveryRequest(String observedPricebookVersion) {
    }

    /** Authenticated internal recovery invocation command. */
    public record RecoveryCommand(
            UUID amendmentId,
            int unitNo,
            UUID tenantId,
            String callerId,
            String authorities,
            String correlationId,
            String observedPricebookVersion,
            boolean hasObservedPricebookPin
    ) {
        public RecoveryCommand {
            authorities = authorities == null ? "" : authorities;
            correlationId = correlationId == null || correlationId.isBlank()
                    ? UUID.randomUUID().toString()
                    : correlationId;
        }

        public RecoveryCommand(
                UUID amendmentId,
                int unitNo,
                UUID tenantId,
                String callerId,
                String authorities,
                String correlationId) {
            this(amendmentId, unitNo, tenantId, callerId, authorities, correlationId, null, false);
        }

        Map<Integer, String> observedPricebookByUnit() {
            if (!hasObservedPricebookPin || observedPricebookVersion == null) {
                return Map.of();
            }
            return Map.of(unitNo, observedPricebookVersion);
        }

        ApplyCommand toApplyCommand() {
            return new ApplyCommand(amendmentId, tenantId, callerId, authorities, correlationId,
                    observedPricebookByUnit(), false);
        }
    }

    /** Expected side effects if an R1 commit were permitted and executed. */
    public record ExpectedEffects(
            int expectedRatePeriodWrites,
            boolean writesLedgerEntry,
            boolean recordsAssetChanges,
            String resultingDocumentStatus
    ) {
    }

    /** Read-only dry-run assessment for a single blocked application unit (writes nothing). */
    public record RecoveryDryRunResult(
            UUID documentId,
            int unitNo,
            String documentStatus,
            String unitStatus,
            String originalBlockReason,
            RecoveryClass recoveryClass,
            boolean retryable,
            boolean eligibleForCommit,
            String proposedObservationDelta,
            String membershipStatus,
            String liveBlockReason,
            ExpectedEffects expectedEffects,
            boolean holdActive,
            String holdExplanation
    ) {
    }

    /** Deterministic result of an R1 unchanged-retry recovery commit or idempotent replay. */
    public record RecoveryCommitResult(
            UUID documentId,
            int unitNo,
            String documentStatus,
            String unitStatus,
            String originalBlockReason,
            RecoveryClass recoveryClass,
            RecoveryOutcome outcome,
            boolean replayed,
            Long previousCommercialRevision,
            Long appliedCommercialRevision,
            String applyKeyDigest
    ) {
    }
}
