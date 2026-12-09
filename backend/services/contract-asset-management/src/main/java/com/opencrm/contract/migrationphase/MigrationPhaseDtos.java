package com.opencrm.contract.migrationphase;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DRG-598 read-only DTOs for in-flight contract migration phase manifest previews,
 * owner-gated expansion validation, and coexistence checks.
 *
 * <p>Manifest-carried metric filters ({@code segment}, {@code region}, {@code productLine})
 * travel strictly in the manifest payload so thin {@code contracts} headers gain zero new columns (A6).</p>
 */
public final class MigrationPhaseDtos {

    private MigrationPhaseDtos() {
    }

    public record ManifestMetadata(
            String segment,
            String region,
            String productLine
    ) {
    }

    public record ManifestFilter(
            String segment,
            String region,
            String productLine
    ) {
    }

    /**
     * Trusted approval evidence required whenever a caller requests expanded migration windows
     * beyond the finite 90-day Phase 1 window (DRG-1015).
     */
    public record ExpansionApprovalEvidence(
            String ownerApprovalActor,
            Instant ownerApprovalTimestamp,
            String restorePointId,
            Boolean dryRunVerified,
            String approvalReference
    ) {
    }

    public record PhaseManifestPreviewRequest(
            LocalDate executionDate,
            LocalDate windowEndDate,
            ManifestFilter filter,
            Map<Long, ManifestMetadata> subscriptionMetadata,
            Boolean expansionApproved,
            ExpansionApprovalEvidence approvalEvidence
    ) {
        /** Backward-compatible 5-arg constructor defaulting {@code approvalEvidence} to {@code null}. */
        public PhaseManifestPreviewRequest(
                LocalDate executionDate,
                LocalDate windowEndDate,
                ManifestFilter filter,
                Map<Long, ManifestMetadata> subscriptionMetadata,
                Boolean expansionApproved) {
            this(executionDate, windowEndDate, filter, subscriptionMetadata, expansionApproved, null);
        }
    }

    public record PhaseManifestPreviewResponse(
            LocalDate executionDate,
            LocalDate windowStartDate,
            LocalDate windowEndDate,
            List<Long> manifestSubscriptionIds,
            List<Long> excludedSubscriptionIds,
            boolean backfillInvoked,
            boolean headerWritten,
            boolean oq11FlagChanged,
            boolean s7HeadersOnly,
            boolean syntheticHistoryIncluded,
            boolean drg660TrackSeparate,
            boolean drg657TrackSeparate
    ) {
    }

    public record PhaseExpansionValidationRequest(
            LocalDate executionDate,
            LocalDate windowEndDate,
            String ownerApprovalActor,
            Instant ownerApprovalTimestamp,
            String restorePointId,
            Boolean dryRunVerified,
            List<Long> candidateSubscriptionIds,
            ManifestFilter filter,
            Map<Long, ManifestMetadata> subscriptionMetadata
    ) {
    }

    public record PhaseExpansionValidationResponse(
            boolean expansionValidated,
            boolean expansionApplied,
            boolean backfillInvoked,
            boolean headerWritten,
            boolean oq11FlagChanged,
            boolean s7HeadersOnly,
            boolean syntheticHistoryIncluded,
            boolean drg660TrackSeparate,
            boolean drg657TrackSeparate,
            String ownerApprovalActor,
            Instant ownerApprovalTimestamp,
            String restorePointId,
            List<Long> matchedSubscriptionIds,
            List<Long> excludedSubscriptionIds
    ) {
    }

    public record CoexistenceCheckResponse(
            Long subscriptionId,
            UUID contractId,
            boolean headerWritten,
            boolean oq11FlagChanged,
            String acceptancePath
    ) {
    }
}
