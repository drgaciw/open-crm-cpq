package com.opencrm.contract.usage.provenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.usage.ingestion.UsagePayloadDigest;
import com.opencrm.contract.usage.ingestion.UsageRecord;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.AttestReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingResponse;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CreateSnapshotRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.MeterReadingDisputeDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.OpenMeterDisputeRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.SnapshotReadingDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.TrueUpMeterSnapshotDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.UsageReadingProvenanceDto;
import com.opencrm.security.Caller;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-570 meter reading provenance, attestation, superseding correction, frozen SHA-256 true-up
 * snapshots, and pre-/post-freeze dispute handling.
 */
@Service
public class MeterProvenanceAndSnapshotService {

    public static final String USAGE_RECORD_NOT_FOUND = "USAGE_RECORD_NOT_FOUND";
    public static final String SNAPSHOT_NOT_FOUND = "SNAPSHOT_NOT_FOUND";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String ATTESTATION_ACTOR_REQUIRED = "ATTESTATION_ACTOR_REQUIRED";
    public static final String ATTESTATION_METHOD_REQUIRED = "ATTESTATION_METHOD_REQUIRED";
    public static final String READING_NOT_ATTESTED = "READING_NOT_ATTESTED";
    public static final String READING_DISPUTED = "READING_DISPUTED";
    public static final String READING_ALREADY_CORRECTED = "READING_ALREADY_CORRECTED";
    public static final String READING_OUT_OF_SCOPE = "READING_OUT_OF_SCOPE";
    public static final String EMPTY_SNAPSHOT = "EMPTY_SNAPSHOT";
    public static final String SNAPSHOT_ALREADY_FROZEN = "SNAPSHOT_ALREADY_FROZEN";
    public static final String IDEMPOTENCY_KEY_ALREADY_USED = "IDEMPOTENCY_KEY_ALREADY_USED";

    private static final Set<String> DISALLOWED_EXTERNAL_METHODS = Set.of("AUTO", "AUTO_ATTEST", "AUTOMATIC");

    private final UsageRecordRepository usageRecordRepository;
    private final TrueUpMeterSnapshotRepository snapshotRepository;
    private final TrueUpMeterSnapshotReadingRepository snapshotReadingRepository;
    private final MeterReadingDisputeRepository disputeRepository;
    private final Clock clock;

    @Autowired
    public MeterProvenanceAndSnapshotService(
            UsageRecordRepository usageRecordRepository,
            TrueUpMeterSnapshotRepository snapshotRepository,
            TrueUpMeterSnapshotReadingRepository snapshotReadingRepository,
            MeterReadingDisputeRepository disputeRepository) {
        this(usageRecordRepository, snapshotRepository, snapshotReadingRepository, disputeRepository, Clock.systemUTC());
    }

    MeterProvenanceAndSnapshotService(
            UsageRecordRepository usageRecordRepository,
            TrueUpMeterSnapshotRepository snapshotRepository,
            TrueUpMeterSnapshotReadingRepository snapshotReadingRepository,
            MeterReadingDisputeRepository disputeRepository,
            Clock clock) {
        this.usageRecordRepository = usageRecordRepository;
        this.snapshotRepository = snapshotRepository;
        this.snapshotReadingRepository = snapshotReadingRepository;
        this.disputeRepository = disputeRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public UsageReadingProvenanceDto getReading(UUID tenantId, UUID usageRecordId) {
        UUID verifiedTenant = requireTenant(tenantId);
        UsageRecord record = requireOwnedRecord(verifiedTenant, usageRecordId);
        return toReadingDto(record);
    }

    @Transactional
    public UsageReadingProvenanceDto attestReading(
            UUID tenantId,
            String actorId,
            UUID usageRecordId,
            AttestReadingRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireNamedInternalActor(actorId);
        if (request == null || request.attestationMethod() == null || request.attestationMethod().isBlank()) {
            throw new BusinessException("attestationMethod is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ATTESTATION_METHOD_REQUIRED);
        }
        String method = request.attestationMethod().trim();

        UsageRecord record = requireOwnedRecord(verifiedTenant, usageRecordId);
        if (record.getReadingStatus() == MeterReadingStatus.CORRECTED) {
            throw new BusinessException(
                    "Superseded CORRECTED reading " + record.getId() + " cannot be attested",
                    HttpStatus.CONFLICT, READING_ALREADY_CORRECTED);
        }
        if (record.getReadingStatus() == MeterReadingStatus.DISPUTED) {
            throw new BusinessException(
                    "DISPUTED reading " + record.getId() + " cannot be attested while disputed",
                    HttpStatus.CONFLICT, READING_DISPUTED);
        }

        if ((record.getSourceKind() == MeterSourceKind.CUSTOMER_DECLARATION
                || record.getSourceKind() == MeterSourceKind.LICENCE_SERVER_LOG)
                && DISALLOWED_EXTERNAL_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            throw new BusinessException(
                    "External source " + record.getSourceKind()
                            + " cannot be auto-attested; explicit internal attestationMethod is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ATTESTATION_METHOD_REQUIRED);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        record.markAttested(verifiedActor, now, method);
        UsageRecord saved = usageRecordRepository.saveAndFlush(record);
        return toReadingDto(saved);
    }

    @Transactional
    public CorrectReadingResponse correctReading(
            UUID tenantId,
            String actorId,
            UUID priorRecordId,
            CorrectReadingRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireNamedInternalActor(actorId);
        if (request == null || request.idempotencyKey() == null || request.idempotencyKey().isBlank()
                || request.quantity() == null || request.quantity().signum() < 0) {
            throw new BusinessException("idempotencyKey and non-negative quantity are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        String idempotencyKey = request.idempotencyKey().trim();
        UsageRecord prior = requireOwnedRecord(verifiedTenant, priorRecordId);
        if (prior.getReadingStatus() == MeterReadingStatus.CORRECTED) {
            throw new BusinessException(
                    "Reading " + prior.getId()
                            + " is already CORRECTED; submit further corrections against its active replacement",
                    HttpStatus.CONFLICT,
                    READING_ALREADY_CORRECTED);
        }

        if (usageRecordRepository.findByTenantIdAndIdempotencyKey(verifiedTenant, idempotencyKey).isPresent()) {
            throw new BusinessException("idempotencyKey already exists: " + idempotencyKey,
                    HttpStatus.CONFLICT, IDEMPOTENCY_KEY_ALREADY_USED);
        }

        // Mark prior CORRECTED without mutating its immutable quantity, payloadDigest, or any frozen snapshot hash
        prior.markCorrected();
        UsageRecord savedPrior = usageRecordRepository.saveAndFlush(prior);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        BigDecimal normalizedQty = request.quantity().setScale(UsagePayloadDigest.QUANTITY_SCALE, RoundingMode.HALF_UP);
        String sourceSystem = request.sourceSystem() != null && !request.sourceSystem().isBlank()
                ? request.sourceSystem().trim()
                : prior.getSourceSystem();
        String sourceRef = request.sourceReference() != null && !request.sourceReference().isBlank()
                ? request.sourceReference().trim()
                : prior.getSourceReference();
        MeterSourceKind sourceKind = request.sourceKind() != null ? request.sourceKind() : prior.getSourceKind();

        String newDigest = UsagePayloadDigest.compute(
                verifiedTenant,
                prior.getSubscriptionId(),
                prior.getContractId(),
                prior.getMetricCode(),
                normalizedQty,
                prior.getUnitOfMeasure(),
                prior.getWindowStart(),
                prior.getWindowEnd(),
                sourceSystem,
                sourceRef,
                prior.isLateArrival());

        UsageRecord superseding = UsageRecord.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .idempotencyKey(idempotencyKey)
                .payloadDigest(newDigest)
                .subscriptionId(prior.getSubscriptionId())
                .contractId(prior.getContractId())
                .metricCode(prior.getMetricCode())
                .quantity(normalizedQty)
                .unitOfMeasure(prior.getUnitOfMeasure())
                .windowStart(prior.getWindowStart())
                .windowEnd(prior.getWindowEnd())
                .ingestedAt(now)
                .lateArrival(prior.isLateArrival())
                .sourceSystem(sourceSystem)
                .sourceReference(sourceRef)
                .createdAt(now)
                .createdBy(verifiedActor)
                .readingStatus(MeterReadingStatus.PROVISIONAL)
                .sourceKind(sourceKind)
                .supersedesRecordId(prior.getId())
                .build();
        UsageRecord savedSuperseding;
        try {
            savedSuperseding = usageRecordRepository.saveAndFlush(superseding);
        } catch (DataIntegrityViolationException ex) {
            if (String.valueOf(ex.getMostSpecificCause().getMessage())
                    .contains("uq_usage_records_single_supersession")) {
                throw new BusinessException(
                        "Reading " + prior.getId()
                                + " is already CORRECTED; submit further corrections against its active replacement",
                        HttpStatus.CONFLICT,
                        READING_ALREADY_CORRECTED);
            }
            throw ex;
        }

        return new CorrectReadingResponse(toReadingDto(savedPrior), toReadingDto(savedSuperseding));
    }

    @Transactional
    public TrueUpMeterSnapshotDto createSnapshot(
            UUID tenantId,
            String actorId,
            CreateSnapshotRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireNamedInternalActor(actorId);
        if (request == null || request.contractId() == null
                || request.subscriptionId() == null || request.subscriptionId().isBlank()
                || request.metricCode() == null || request.metricCode().isBlank()
                || request.windowStart() == null || request.windowEnd() == null
                || !request.windowEnd().isAfter(request.windowStart())
                || request.policyVersion() == null || request.policyVersion().isBlank()) {
            throw new BusinessException("Valid contractId, subscriptionId, metricCode, window, and policyVersion are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String subId = request.subscriptionId().trim();
        String metricCode = request.metricCode().trim();
        Instant windowStart = request.windowStart().truncatedTo(ChronoUnit.MICROS);
        Instant windowEnd = request.windowEnd().truncatedTo(ChronoUnit.MICROS);

        List<UsageRecord> selectedRecords = new ArrayList<>();
        if (request.usageRecordIds() != null && !request.usageRecordIds().isEmpty()) {
            for (UUID recordId : new LinkedHashSet<>(request.usageRecordIds())) {
                UsageRecord record = requireOwnedRecord(verifiedTenant, recordId);
                validateReadingInSnapshotScope(record, request.contractId(), subId, metricCode, windowStart, windowEnd);
                selectedRecords.add(record);
            }
        } else {
            List<UsageRecord> inWindow = usageRecordRepository
                    .findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                            verifiedTenant, subId, metricCode, windowStart, windowEnd);
            for (UsageRecord r : inWindow) {
                if (r.getReadingStatus() != MeterReadingStatus.CORRECTED) {
                    selectedRecords.add(r);
                }
            }
        }

        TrueUpMeterSnapshot snapshot = TrueUpMeterSnapshot.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .contractId(request.contractId())
                .subscriptionId(subId)
                .metricCode(metricCode)
                .windowStart(windowStart)
                .windowEnd(windowEnd)
                .status(TrueUpSnapshotStatus.OPEN)
                .policyVersion(request.policyVersion().trim())
                .createdAt(now)
                .createdBy(verifiedActor)
                .build();
        TrueUpMeterSnapshot savedSnapshot = snapshotRepository.saveAndFlush(snapshot);

        List<TrueUpMeterSnapshotReading> pinnedRows = new ArrayList<>();
        for (UsageRecord r : selectedRecords) {
            TrueUpMeterSnapshotReading pinned = TrueUpMeterSnapshotReading.builder()
                    .id(UUID.randomUUID())
                    .tenantId(verifiedTenant)
                    .snapshotId(savedSnapshot.getId())
                    .usageRecordId(r.getId())
                    .pinnedQuantity(r.getQuantity())
                    .pinnedStatus(r.getReadingStatus())
                    .pinnedDigest(r.getPayloadDigest())
                    .createdAt(now)
                    .build();
            pinnedRows.add(snapshotReadingRepository.saveAndFlush(pinned));
        }

        return toSnapshotDto(savedSnapshot, pinnedRows);
    }

    @Transactional
    public TrueUpMeterSnapshotDto freezeSnapshot(UUID tenantId, String actorId, UUID snapshotId) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireNamedInternalActor(actorId);

        TrueUpMeterSnapshot snapshot = snapshotRepository.findByIdAndTenantId(snapshotId, verifiedTenant)
                .orElseThrow(() -> new BusinessException(
                        "Snapshot not found: " + snapshotId, HttpStatus.NOT_FOUND, SNAPSHOT_NOT_FOUND));
        if (snapshot.getStatus() == TrueUpSnapshotStatus.FROZEN) {
            throw new BusinessException("Snapshot " + snapshotId + " is already FROZEN",
                    HttpStatus.CONFLICT, SNAPSHOT_ALREADY_FROZEN);
        }

        List<TrueUpMeterSnapshotReading> pinnedReadings = snapshotReadingRepository
                .findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(verifiedTenant, snapshotId);
        if (pinnedReadings.isEmpty()) {
            throw new BusinessException("Cannot freeze empty snapshot " + snapshotId,
                    HttpStatus.UNPROCESSABLE_CONTENT, EMPTY_SNAPSHOT);
        }

        // Verify live status of EVERY reading in the snapshot before freezing
        for (TrueUpMeterSnapshotReading pinned : pinnedReadings) {
            UsageRecord live = requireOwnedRecord(verifiedTenant, pinned.getUsageRecordId());
            if (live.getReadingStatus() == MeterReadingStatus.DISPUTED) {
                throw new BusinessException(
                        "Cannot freeze snapshot " + snapshotId + ": usageRecordId=" + live.getId()
                                + " has readingStatus=" + live.getReadingStatus(),
                        HttpStatus.CONFLICT, READING_DISPUTED);
            }
            if (live.getReadingStatus() != MeterReadingStatus.ATTESTED) {
                throw new BusinessException(
                        "Cannot freeze snapshot " + snapshotId + ": usageRecordId=" + live.getId()
                                + " has readingStatus=" + live.getReadingStatus() + " (must be ATTESTED)",
                        HttpStatus.UNPROCESSABLE_CONTENT, READING_NOT_ATTESTED);
            }
            if (pinned.getPinnedStatus() != MeterReadingStatus.ATTESTED) {
                pinned.setPinnedStatus(MeterReadingStatus.ATTESTED);
                snapshotReadingRepository.saveAndFlush(pinned);
            }
        }

        String contentHash = computeSnapshotHash(snapshot, pinnedReadings);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        snapshot.setStatus(TrueUpSnapshotStatus.FROZEN);
        snapshot.setContentHash(contentHash);
        snapshot.setFrozenAt(now);
        snapshot.setFrozenBy(verifiedActor);
        TrueUpMeterSnapshot frozen = snapshotRepository.saveAndFlush(snapshot);

        return toSnapshotDto(frozen, pinnedReadings);
    }

    @Transactional
    public MeterReadingDisputeDto openDispute(UUID tenantId, String actorId, OpenMeterDisputeRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireNamedInternalActor(actorId);
        if (request == null || request.usageRecordId() == null
                || request.reason() == null || request.reason().isBlank()) {
            throw new BusinessException("usageRecordId and reason are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        UsageRecord record = requireOwnedRecord(verifiedTenant, request.usageRecordId());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String reason = request.reason().trim();

        Optional<TrueUpMeterSnapshot> frozenSnapshot = findFrozenSnapshotContaining(
                verifiedTenant, record.getId(), request.snapshotId());

        if (frozenSnapshot.isPresent()) {
            // Post-freeze dispute sits beside the frozen snapshot: NEVER mutates snapshot, hash, or ATTESTED reading
            MeterReadingDispute postFreezeDispute = MeterReadingDispute.builder()
                    .id(UUID.randomUUID())
                    .tenantId(verifiedTenant)
                    .usageRecordId(record.getId())
                    .snapshotId(frozenSnapshot.get().getId())
                    .postFreeze(true)
                    .status(MeterDisputeStatus.CREDIT_NOTE_PROPOSED)
                    .writesSnapshot(false)
                    .reopensSnapshot(false)
                    .applied(false)
                    .reason(reason)
                    .openedBy(verifiedActor)
                    .openedAt(now)
                    .build();
            return toDisputeDto(disputeRepository.saveAndFlush(postFreezeDispute));
        }

        // Pre-freeze dispute marks ONLY this reading DISPUTED; unrelated snapshots/subscriptions stay unblocked
        record.markDisputed();
        usageRecordRepository.saveAndFlush(record);

        MeterReadingDispute preFreezeDispute = MeterReadingDispute.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .usageRecordId(record.getId())
                .snapshotId(request.snapshotId())
                .postFreeze(false)
                .status(MeterDisputeStatus.OPEN)
                .writesSnapshot(false)
                .reopensSnapshot(false)
                .applied(false)
                .reason(reason)
                .openedBy(verifiedActor)
                .openedAt(now)
                .build();
        return toDisputeDto(disputeRepository.saveAndFlush(preFreezeDispute));
    }

    @Transactional(readOnly = true)
    public TrueUpMeterSnapshotDto getSnapshot(UUID tenantId, UUID snapshotId) {
        UUID verifiedTenant = requireTenant(tenantId);
        TrueUpMeterSnapshot snapshot = snapshotRepository.findByIdAndTenantId(snapshotId, verifiedTenant)
                .orElseThrow(() -> new BusinessException(
                        "Snapshot not found: " + snapshotId, HttpStatus.NOT_FOUND, SNAPSHOT_NOT_FOUND));
        List<TrueUpMeterSnapshotReading> readings = snapshotReadingRepository
                .findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(verifiedTenant, snapshotId);
        return toSnapshotDto(snapshot, readings);
    }

    @Transactional(readOnly = true)
    public List<MeterReadingDisputeDto> listDisputesForRecord(UUID tenantId, UUID usageRecordId) {
        UUID verifiedTenant = requireTenant(tenantId);
        requireOwnedRecord(verifiedTenant, usageRecordId);
        return disputeRepository.findByTenantIdAndUsageRecordIdOrderByOpenedAtAscIdAsc(verifiedTenant, usageRecordId)
                .stream()
                .map(MeterProvenanceAndSnapshotService::toDisputeDto)
                .toList();
    }

    static String computeSnapshotHash(TrueUpMeterSnapshot snapshot, List<TrueUpMeterSnapshotReading> readings) {
        List<TrueUpMeterSnapshotReading> sorted = readings.stream()
                .sorted(Comparator.comparing(r -> r.getUsageRecordId().toString()))
                .toList();

        StringBuilder canonical = new StringBuilder(256);
        UsagePayloadDigest.appendField(canonical, "v2");
        UsagePayloadDigest.appendField(canonical, snapshot.getPolicyVersion());
        UsagePayloadDigest.appendField(canonical, snapshot.getContractId() == null ? "" : snapshot.getContractId().toString());
        UsagePayloadDigest.appendField(canonical, snapshot.getSubscriptionId());
        UsagePayloadDigest.appendField(canonical, snapshot.getMetricCode());
        UsagePayloadDigest.appendField(canonical, snapshot.getWindowStart().truncatedTo(ChronoUnit.MICROS).toString());
        UsagePayloadDigest.appendField(canonical, snapshot.getWindowEnd().truncatedTo(ChronoUnit.MICROS).toString());
        UsagePayloadDigest.appendField(canonical, Integer.toString(sorted.size()));

        for (TrueUpMeterSnapshotReading r : sorted) {
            UsagePayloadDigest.appendField(canonical, r.getUsageRecordId().toString());
            UsagePayloadDigest.appendField(canonical, r.getPinnedQuantity()
                    .setScale(UsagePayloadDigest.QUANTITY_SCALE, RoundingMode.HALF_UP)
                    .toPlainString());
            UsagePayloadDigest.appendField(canonical, r.getPinnedDigest());
            UsagePayloadDigest.appendField(canonical, r.getPinnedStatus().name());
        }

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static void validateReadingInSnapshotScope(
            UsageRecord record,
            UUID expectedContractId,
            String expectedSubscriptionId,
            String expectedMetricCode,
            Instant expectedWindowStart,
            Instant expectedWindowEnd) {
        if (record.getReadingStatus() == MeterReadingStatus.CORRECTED) {
            throw new BusinessException(
                    "Superseded CORRECTED reading " + record.getId() + " cannot be pinned in a snapshot",
                    HttpStatus.CONFLICT,
                    READING_ALREADY_CORRECTED);
        }
        if (!expectedSubscriptionId.equals(record.getSubscriptionId())) {
            throw outOfScope(record.getId(), "subscriptionId", expectedSubscriptionId, record.getSubscriptionId());
        }
        if (!expectedMetricCode.equals(record.getMetricCode())) {
            throw outOfScope(record.getId(), "metricCode", expectedMetricCode, record.getMetricCode());
        }
        String recordContract = record.getContractId() == null ? null : record.getContractId().trim();
        if (recordContract == null || !expectedContractId.toString().equals(recordContract)) {
            throw outOfScope(record.getId(), "contractId", expectedContractId.toString(), recordContract);
        }
        if (record.getWindowStart() == null || record.getWindowEnd() == null
                || !record.getWindowEnd().isAfter(expectedWindowStart)
                || !record.getWindowStart().isBefore(expectedWindowEnd)) {
            throw outOfScope(record.getId(), "window",
                    expectedWindowStart + ".." + expectedWindowEnd,
                    record.getWindowStart() + ".." + record.getWindowEnd());
        }
    }

    private static BusinessException outOfScope(UUID recordId, String field, String expected, String actual) {
        return new BusinessException(
                "Usage record " + recordId + " is outside requested snapshot scope on " + field
                        + " (expected=" + expected + ", actual=" + actual + ")",
                HttpStatus.UNPROCESSABLE_CONTENT,
                READING_OUT_OF_SCOPE);
    }

    private Optional<TrueUpMeterSnapshot> findFrozenSnapshotContaining(
            UUID tenantId, UUID usageRecordId, UUID preferredSnapshotId) {
        List<TrueUpMeterSnapshotReading> links =
                snapshotReadingRepository.findByTenantIdAndUsageRecordId(tenantId, usageRecordId);
        if (preferredSnapshotId != null) {
            for (TrueUpMeterSnapshotReading link : links) {
                if (preferredSnapshotId.equals(link.getSnapshotId())) {
                    Optional<TrueUpMeterSnapshot> snap = snapshotRepository.findByIdAndTenantId(preferredSnapshotId, tenantId);
                    if (snap.isPresent() && snap.get().getStatus() == TrueUpSnapshotStatus.FROZEN) {
                        return snap;
                    }
                }
            }
        }
        for (TrueUpMeterSnapshotReading link : links) {
            Optional<TrueUpMeterSnapshot> snap = snapshotRepository.findByIdAndTenantId(link.getSnapshotId(), tenantId);
            if (snap.isPresent() && snap.get().getStatus() == TrueUpSnapshotStatus.FROZEN) {
                return snap;
            }
        }
        return Optional.empty();
    }

    private UsageRecord requireOwnedRecord(UUID tenantId, UUID usageRecordId) {
        if (usageRecordId == null) {
            throw new BusinessException("usageRecordId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        return usageRecordRepository.findById(usageRecordId)
                .filter(r -> tenantId.equals(r.getTenantId()))
                .orElseThrow(() -> new BusinessException(
                        "Usage record not found: " + usageRecordId, HttpStatus.NOT_FOUND, USAGE_RECORD_NOT_FOUND));
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String requireNamedInternalActor(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            throw new BusinessException("Named internal caller actor is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ATTESTATION_ACTOR_REQUIRED);
        }
        String trimmed = actorId.trim();
        if (trimmed.startsWith(Caller.SERVICE_PREFIX)) {
            throw new BusinessException("Service-only actor cannot perform named internal attestation/action",
                    HttpStatus.UNPROCESSABLE_CONTENT, ATTESTATION_ACTOR_REQUIRED);
        }
        return trimmed;
    }

    private static UsageReadingProvenanceDto toReadingDto(UsageRecord r) {
        return new UsageReadingProvenanceDto(
                r.getId(),
                r.getSubscriptionId(),
                r.getContractId(),
                r.getMetricCode(),
                r.getQuantity(),
                r.getUnitOfMeasure(),
                r.getWindowStart(),
                r.getWindowEnd(),
                r.getPayloadDigest(),
                r.getReadingStatus(),
                r.getSourceKind(),
                r.getAttestedBy(),
                r.getAttestedAt(),
                r.getAttestationMethod(),
                r.getSupersedesRecordId()
        );
    }

    private static TrueUpMeterSnapshotDto toSnapshotDto(
            TrueUpMeterSnapshot s, List<TrueUpMeterSnapshotReading> readings) {
        List<SnapshotReadingDto> readingDtos = readings.stream()
                .sorted(Comparator.comparing(r -> r.getUsageRecordId().toString()))
                .map(r -> new SnapshotReadingDto(
                        r.getId(),
                        r.getUsageRecordId(),
                        r.getPinnedQuantity(),
                        r.getPinnedStatus(),
                        r.getPinnedDigest()))
                .toList();
        return new TrueUpMeterSnapshotDto(
                s.getId(),
                s.getContractId(),
                s.getSubscriptionId(),
                s.getMetricCode(),
                s.getWindowStart(),
                s.getWindowEnd(),
                s.getStatus(),
                s.getContentHash(),
                s.getFrozenAt(),
                s.getFrozenBy(),
                s.getPolicyVersion(),
                readingDtos
        );
    }

    private static MeterReadingDisputeDto toDisputeDto(MeterReadingDispute d) {
        return new MeterReadingDisputeDto(
                d.getId(),
                d.getUsageRecordId(),
                d.getSnapshotId(),
                d.isPostFreeze(),
                d.getStatus(),
                d.isWritesSnapshot(),
                d.isReopensSnapshot(),
                d.isApplied(),
                d.getReason(),
                d.getOpenedBy(),
                d.getOpenedAt()
        );
    }
}
