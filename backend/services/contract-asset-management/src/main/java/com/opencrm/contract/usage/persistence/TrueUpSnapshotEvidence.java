package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.UsageObservation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Server-owned attested frozen snapshot evidence used to price a DRG-570 true-up.
 * Status, hash, and readings are loaded from persistence; callers cannot supply them.
 */
public record TrueUpSnapshotEvidence(
        UUID snapshotId,
        UUID tenantId,
        UUID contractId,
        String subscriptionId,
        String metricCode,
        Instant windowStart,
        Instant windowEnd,
        TrueUpSnapshotStatus status,
        String contentHash,
        boolean hasBlockingDispute,
        List<PinnedReading> readings) {

    public TrueUpSnapshotEvidence {
        readings = readings == null ? List.of() : List.copyOf(readings);
    }

    public record PinnedReading(
            UUID usageRecordId,
            java.math.BigDecimal pinnedQuantity,
            MeterReadingStatus pinnedStatus,
            String pinnedDigest,
            Instant windowStart,
            Instant windowEnd,
            boolean lateArrival,
            UUID supersedesRecordId,
            MeterReadingStatus liveStatus) {

        public UsageObservation toObservation() {
            return new UsageObservation(usageRecordId, pinnedQuantity, windowStart, windowEnd, lateArrival);
        }
    }
}
