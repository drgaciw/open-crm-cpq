package com.opencrm.contract.usage.persistence;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.usage.ingestion.UsageRecord;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence.PinnedReading;
import com.opencrm.contract.usage.provenance.MeterDisputeStatus;
import com.opencrm.contract.usage.provenance.MeterReadingDispute;
import com.opencrm.contract.usage.provenance.MeterReadingDisputeRepository;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpMeterSnapshot;
import com.opencrm.contract.usage.provenance.TrueUpMeterSnapshotReading;
import com.opencrm.contract.usage.provenance.TrueUpMeterSnapshotReadingRepository;
import com.opencrm.contract.usage.provenance.TrueUpMeterSnapshotRepository;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.UsageRatingException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Loads DRG-570 snapshot evidence from server records and refuses anything that is not an
 * attested, frozen, undisputed, complete window.
 */
@Service
public class TrueUpSnapshotEvidenceLoader {

    public static final String SNAPSHOT_REQUIRED = "TRUEUP_SNAPSHOT_REQUIRED";
    public static final String SNAPSHOT_NOT_FROZEN = "TRUEUP_SNAPSHOT_NOT_FROZEN";
    public static final String SNAPSHOT_NOT_ATTESTED = "TRUEUP_SNAPSHOT_NOT_ATTESTED";
    public static final String SNAPSHOT_DISPUTED = "TRUEUP_SNAPSHOT_DISPUTED";
    public static final String SNAPSHOT_INCOMPLETE = "TRUEUP_SNAPSHOT_INCOMPLETE";
    public static final String SNAPSHOT_SCOPE_MISMATCH = "TRUEUP_SNAPSHOT_SCOPE_MISMATCH";

    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final TrueUpMeterSnapshotRepository snapshotRepository;
    private final TrueUpMeterSnapshotReadingRepository snapshotReadingRepository;
    private final UsageRecordRepository usageRecordRepository;
    private final MeterReadingDisputeRepository disputeRepository;

    public TrueUpSnapshotEvidenceLoader(
            TrueUpMeterSnapshotRepository snapshotRepository,
            TrueUpMeterSnapshotReadingRepository snapshotReadingRepository,
            UsageRecordRepository usageRecordRepository,
            MeterReadingDisputeRepository disputeRepository) {
        this.snapshotRepository = snapshotRepository;
        this.snapshotReadingRepository = snapshotReadingRepository;
        this.usageRecordRepository = usageRecordRepository;
        this.disputeRepository = disputeRepository;
    }

    @Transactional(readOnly = true)
    public TrueUpSnapshotEvidence load(UUID tenantId, UUID snapshotId) {
        if (snapshotId == null) {
            throw new UsageRatingException(
                    "snapshotId is required; true-up pricing reads only an attested frozen snapshot",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_REQUIRED);
        }
        TrueUpMeterSnapshot snapshot = snapshotRepository.findByIdAndTenantId(snapshotId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("TrueUpMeterSnapshot", snapshotId.toString()));
        List<TrueUpMeterSnapshotReading> pinned = snapshotReadingRepository
                .findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(tenantId, snapshotId);

        List<PinnedReading> readings = new ArrayList<>();
        boolean blockingDispute = hasBlockingDispute(tenantId, snapshotId, null);
        for (TrueUpMeterSnapshotReading row : pinned) {
            UsageRecord live = usageRecordRepository.findById(row.getUsageRecordId())
                    .filter(record -> tenantId.equals(record.getTenantId()))
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "UsageRecord", row.getUsageRecordId().toString()));
            if (hasBlockingDispute(tenantId, snapshotId, live.getId())) {
                blockingDispute = true;
            }
            readings.add(new PinnedReading(
                    live.getId(),
                    row.getPinnedQuantity(),
                    row.getPinnedStatus(),
                    row.getPinnedDigest(),
                    live.getWindowStart(),
                    live.getWindowEnd(),
                    live.isLateArrival(),
                    live.getSupersedesRecordId(),
                    live.getReadingStatus()));
        }

        return new TrueUpSnapshotEvidence(
                snapshot.getId(),
                snapshot.getTenantId(),
                snapshot.getContractId(),
                snapshot.getSubscriptionId(),
                snapshot.getMetricCode(),
                snapshot.getWindowStart(),
                snapshot.getWindowEnd(),
                snapshot.getStatus(),
                snapshot.getContentHash(),
                blockingDispute,
                readings);
    }

    public TrueUpSnapshotEvidence requireEligible(
            UUID tenantId,
            UUID snapshotId,
            String subscriptionId,
            String metricCode,
            String contractId) {
        TrueUpSnapshotEvidence evidence = load(tenantId, snapshotId);
        if (evidence.status() != TrueUpSnapshotStatus.FROZEN
                || evidence.contentHash() == null
                || !SHA256_HEX.matcher(evidence.contentHash()).matches()) {
            throw new UsageRatingException(
                    "True-up requires a FROZEN snapshot with a SHA-256 content hash; snapshot "
                            + snapshotId + " is " + evidence.status(),
                    HttpStatus.CONFLICT, SNAPSHOT_NOT_FROZEN);
        }
        if (subscriptionId != null && !subscriptionId.equals(evidence.subscriptionId())) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " subscription does not match the true-up request",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_SCOPE_MISMATCH);
        }
        if (metricCode != null && !metricCode.equals(evidence.metricCode())) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " metric does not match the true-up request",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_SCOPE_MISMATCH);
        }
        if (contractId != null && evidence.contractId() != null
                && !contractId.equals(evidence.contractId().toString())) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " contract does not match the true-up request",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_SCOPE_MISMATCH);
        }
        if (evidence.hasBlockingDispute()) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " has an open or post-freeze dispute and must go to review",
                    HttpStatus.CONFLICT, SNAPSHOT_DISPUTED);
        }
        if (evidence.readings().isEmpty()) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " has no pinned readings",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_INCOMPLETE);
        }
        for (PinnedReading reading : evidence.readings()) {
            if (reading.pinnedStatus() != MeterReadingStatus.ATTESTED
                    || reading.pinnedDigest() == null
                    || !SHA256_HEX.matcher(reading.pinnedDigest()).matches()) {
                throw new UsageRatingException(
                        "Snapshot " + snapshotId + " contains a reading that is not ATTESTED",
                        HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_NOT_ATTESTED);
            }
        }
        if (!readingsInsideWindow(evidence) || !coversMeasurementWindow(evidence)) {
            throw new UsageRatingException(
                    "Snapshot " + snapshotId + " does not completely cover the measurement window",
                    HttpStatus.UNPROCESSABLE_CONTENT, SNAPSHOT_INCOMPLETE);
        }
        return evidence;
    }

    private boolean hasBlockingDispute(UUID tenantId, UUID snapshotId, UUID usageRecordId) {
        List<MeterReadingDispute> disputes = usageRecordId == null
                ? disputeRepository.findByTenantIdAndSnapshotIdOrderByOpenedAtAscIdAsc(tenantId, snapshotId)
                : disputeRepository.findByTenantIdAndUsageRecordIdOrderByOpenedAtAscIdAsc(tenantId, usageRecordId);
        for (MeterReadingDispute dispute : disputes) {
            if (dispute.getStatus() == MeterDisputeStatus.OPEN
                    || dispute.getStatus() == MeterDisputeStatus.CREDIT_NOTE_PROPOSED) {
                return true;
            }
        }
        return false;
    }

    static boolean readingsInsideWindow(TrueUpSnapshotEvidence evidence) {
        for (PinnedReading reading : evidence.readings()) {
            if (reading.windowStart() == null || reading.windowEnd() == null
                    || reading.windowStart().isBefore(evidence.windowStart())
                    || reading.windowEnd().isAfter(evidence.windowEnd())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Continuous coverage through the snapshot window end. A frozen snapshot that pins only part
     * of its declared window is incomplete even when every included reading lies inside the bounds.
     */
    static boolean coversMeasurementWindow(TrueUpSnapshotEvidence evidence) {
        if (evidence.windowStart() == null || evidence.windowEnd() == null || evidence.readings().isEmpty()) {
            return false;
        }
        List<PinnedReading> sorted = new ArrayList<>(evidence.readings());
        sorted.sort(Comparator.comparing(PinnedReading::windowStart).thenComparing(PinnedReading::usageRecordId));
        Instant covered = evidence.windowStart();
        for (PinnedReading reading : sorted) {
            if (reading.windowStart() == null || reading.windowEnd() == null
                    || reading.windowStart().isAfter(covered)) {
                return false;
            }
            if (reading.windowEnd().isAfter(covered)) {
                covered = reading.windowEnd();
            }
        }
        return covered.equals(evidence.windowEnd());
    }
}
