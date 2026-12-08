package com.opencrm.contract.backfill;

/**
 * DRG-566 DTOs for the Admin-only pure-JDBC legacy amendment history backfill endpoints.
 * Public request DTOs deliberately carry no tenant or actor fields (ADR-016: caller JWT {@code tid} governs).
 */
public final class AmendmentHistoryBackfillDtos {

    private AmendmentHistoryBackfillDtos() {
    }

    public record DryRunResult(
            long originalCandidates,
            long backfilledCandidates,
            long totalCandidates,
            String marker,
            boolean writesPerformed
    ) {
    }

    public record ApplyRequest(
            Boolean dryRunConfirmed
    ) {
    }

    public record ApplyResult(
            long insertedCount,
            String marker,
            boolean idempotentNoOp
    ) {
    }

    public record CompensateResult(
            long removedCount,
            String marker
    ) {
    }
}
