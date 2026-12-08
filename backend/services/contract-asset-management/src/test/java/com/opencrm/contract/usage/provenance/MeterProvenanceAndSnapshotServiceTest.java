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
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.TrueUpMeterSnapshotDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.UsageReadingProvenanceDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-570 {@link MeterProvenanceAndSnapshotService}.
 */
@Tag("unit")
class MeterProvenanceAndSnapshotServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant W_START = Instant.parse("2026-05-01T00:00:00Z");
    private static final Instant W_END = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant FIXED_NOW = Instant.parse("2026-06-02T10:00:00Z");

    private UsageRecordRepository usageRepo;
    private TrueUpMeterSnapshotRepository snapshotRepo;
    private TrueUpMeterSnapshotReadingRepository snapshotReadingRepo;
    private MeterReadingDisputeRepository disputeRepo;
    private MeterProvenanceAndSnapshotService service;

    @BeforeEach
    void setUp() {
        usageRepo = mock(UsageRecordRepository.class);
        snapshotRepo = mock(TrueUpMeterSnapshotRepository.class);
        snapshotReadingRepo = mock(TrueUpMeterSnapshotReadingRepository.class);
        disputeRepo = mock(MeterReadingDisputeRepository.class);
        service = new MeterProvenanceAndSnapshotService(
                usageRepo, snapshotRepo, snapshotReadingRepo, disputeRepo,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        when(usageRepo.saveAndFlush(any(UsageRecord.class))).thenAnswer(inv -> inv.getArgument(0));
        when(snapshotRepo.saveAndFlush(any(TrueUpMeterSnapshot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(snapshotReadingRepo.saveAndFlush(any(TrueUpMeterSnapshotReading.class))).thenAnswer(inv -> inv.getArgument(0));
        when(disputeRepo.saveAndFlush(any(MeterReadingDispute.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void attestReadingRequiresNamedInternalActorAndBlocksAutoAttestForExternalSources() {
        UsageRecord ext = reading(MeterSourceKind.CUSTOMER_DECLARATION, MeterReadingStatus.PROVISIONAL, "100.0000");
        when(usageRepo.findById(ext.getId())).thenReturn(Optional.of(ext));

        // Service actor refused
        assertThatThrownBy(() -> service.attestReading(
                TENANT, "service:contract-asset-management", ext.getId(), new AttestReadingRequest("SIGNED_LOG")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(MeterProvenanceAndSnapshotService.ATTESTATION_ACTOR_REQUIRED));

        // Auto-attest method on CUSTOMER_DECLARATION refused
        assertThatThrownBy(() -> service.attestReading(
                TENANT, "admin-oid", ext.getId(), new AttestReadingRequest("AUTO")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(MeterProvenanceAndSnapshotService.ATTESTATION_METHOD_REQUIRED));

        // Named internal actor + explicit method succeeds
        UsageReadingProvenanceDto attested = service.attestReading(
                TENANT, "admin-oid", ext.getId(), new AttestReadingRequest("MANUAL_AUDIT_SIGN_OFF"));
        assertThat(attested.readingStatus()).isEqualTo(MeterReadingStatus.ATTESTED);
        assertThat(attested.attestedBy()).isEqualTo("admin-oid");
        assertThat(attested.attestationMethod()).isEqualTo("MANUAL_AUDIT_SIGN_OFF");
        assertThat(attested.attestedAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void correctReadingMarksPriorCorrectedWithoutMutatingQuantityOrDigestAndInsertsSupersedingProvisional() {
        UsageRecord prior = reading(MeterSourceKind.LICENCE_SERVER_LOG, MeterReadingStatus.PROVISIONAL, "120.0000");
        String originalDigest = prior.getPayloadDigest();
        when(usageRepo.findById(prior.getId())).thenReturn(Optional.of(prior));
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT, "corr-key-1")).thenReturn(Optional.empty());

        CorrectReadingResponse resp = service.correctReading(
                TENANT, "admin-oid", prior.getId(),
                new CorrectReadingRequest("corr-key-1", new BigDecimal("135.5000"),
                        MeterSourceKind.LICENCE_SERVER_LOG, null, "rev-2"));

        assertThat(resp.priorReading().readingStatus()).isEqualTo(MeterReadingStatus.CORRECTED);
        assertThat(resp.priorReading().quantity()).isEqualByComparingTo("120.0000");
        assertThat(resp.priorReading().payloadDigest()).isEqualTo(originalDigest);

        assertThat(resp.supersedingReading().id()).isNotEqualTo(prior.getId());
        assertThat(resp.supersedingReading().supersedesRecordId()).isEqualTo(prior.getId());
        assertThat(resp.supersedingReading().readingStatus()).isEqualTo(MeterReadingStatus.PROVISIONAL);
        assertThat(resp.supersedingReading().quantity()).isEqualByComparingTo("135.5000");
        assertThat(resp.supersedingReading().payloadDigest()).isNotEqualTo(originalDigest);
    }

    @Test
    void freezeRefusesProvisionalDisputedAndEmptySnapshotsAndFreezesAttestedDeterministically() {
        TrueUpMeterSnapshot open = TrueUpMeterSnapshot.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .contractId(CONTRACT_ID)
                .subscriptionId("SUB-1")
                .metricCode("CORES")
                .windowStart(W_START)
                .windowEnd(W_END)
                .status(TrueUpSnapshotStatus.OPEN)
                .policyVersion("trueup-v1")
                .createdAt(FIXED_NOW)
                .createdBy("admin-oid")
                .build();
        when(snapshotRepo.findByIdAndTenantId(open.getId(), TENANT)).thenReturn(Optional.of(open));

        // Empty snapshot -> 422 EMPTY_SNAPSHOT
        when(snapshotReadingRepo.findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(TENANT, open.getId()))
                .thenReturn(List.of());
        assertThatThrownBy(() -> service.freezeSnapshot(TENANT, "admin-oid", open.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(MeterProvenanceAndSnapshotService.EMPTY_SNAPSHOT));

        // PROVISIONAL reading -> 422 READING_NOT_ATTESTED naming record id and status
        UsageRecord provisional = reading(MeterSourceKind.INTERNAL_TELEMETRY, MeterReadingStatus.PROVISIONAL, "50.0000");
        TrueUpMeterSnapshotReading pinned = pinnedRow(open.getId(), provisional);
        when(snapshotReadingRepo.findByTenantIdAndSnapshotIdOrderByUsageRecordIdAsc(TENANT, open.getId()))
                .thenReturn(List.of(pinned));
        when(usageRepo.findById(provisional.getId())).thenReturn(Optional.of(provisional));

        assertThatThrownBy(() -> service.freezeSnapshot(TENANT, "admin-oid", open.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MeterProvenanceAndSnapshotService.READING_NOT_ATTESTED);
                    assertThat(be.getMessage()).contains(provisional.getId().toString()).contains("PROVISIONAL");
                });

        // DISPUTED reading -> 409 READING_DISPUTED naming record id and status
        provisional.markDisputed();
        assertThatThrownBy(() -> service.freezeSnapshot(TENANT, "admin-oid", open.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MeterProvenanceAndSnapshotService.READING_DISPUTED);
                    assertThat(be.getMessage()).contains(provisional.getId().toString()).contains("DISPUTED");
                });

        // ATTESTED -> FROZEN with 64-hex deterministic SHA-256 contentHash
        provisional.markAttested("admin-oid", FIXED_NOW, "INTERNAL_AUDIT");
        TrueUpMeterSnapshotDto frozen = service.freezeSnapshot(TENANT, "admin-oid", open.getId());
        assertThat(frozen.status()).isEqualTo(TrueUpSnapshotStatus.FROZEN);
        assertThat(frozen.contentHash()).matches("^[0-9a-f]{64}$");
        assertThat(frozen.frozenBy()).isEqualTo("admin-oid");
        assertThat(frozen.frozenAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void postFreezeDisputeSitsBesideFrozenSnapshotWithoutReopeningOrMutatingAttestedReading() {
        UsageRecord attested = reading(MeterSourceKind.INTERNAL_TELEMETRY, MeterReadingStatus.ATTESTED, "80.0000");
        TrueUpMeterSnapshot frozen = TrueUpMeterSnapshot.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .contractId(CONTRACT_ID)
                .subscriptionId("SUB-1")
                .metricCode("CORES")
                .windowStart(W_START)
                .windowEnd(W_END)
                .status(TrueUpSnapshotStatus.FROZEN)
                .contentHash("a".repeat(64))
                .frozenAt(FIXED_NOW)
                .frozenBy("admin-oid")
                .policyVersion("trueup-v1")
                .createdAt(FIXED_NOW)
                .createdBy("admin-oid")
                .build();
        TrueUpMeterSnapshotReading link = pinnedRow(frozen.getId(), attested);

        when(usageRepo.findById(attested.getId())).thenReturn(Optional.of(attested));
        when(snapshotReadingRepo.findByTenantIdAndUsageRecordId(TENANT, attested.getId())).thenReturn(List.of(link));
        when(snapshotRepo.findByIdAndTenantId(frozen.getId(), TENANT)).thenReturn(Optional.of(frozen));

        MeterReadingDisputeDto dispute = service.openDispute(
                TENANT, "sales-oid",
                new OpenMeterDisputeRequest(attested.getId(), frozen.getId(), "Post-freeze overcount claim"));

        assertThat(dispute.postFreeze()).isTrue();
        assertThat(dispute.status()).isEqualTo(MeterDisputeStatus.CREDIT_NOTE_PROPOSED);
        assertThat(dispute.writesSnapshot()).isFalse();
        assertThat(dispute.reopensSnapshot()).isFalse();
        assertThat(dispute.applied()).isFalse();
        assertThat(frozen.getStatus()).isEqualTo(TrueUpSnapshotStatus.FROZEN);
        assertThat(frozen.getContentHash()).isEqualTo("a".repeat(64));
        assertThat(attested.getReadingStatus()).isEqualTo(MeterReadingStatus.ATTESTED);
    }

    private static UsageRecord reading(MeterSourceKind sourceKind, MeterReadingStatus status, String qty) {
        UUID id = UUID.randomUUID();
        BigDecimal quantity = new BigDecimal(qty);
        String digest = UsagePayloadDigest.compute(
                TENANT, "SUB-1", CONTRACT_ID.toString(), "CORES",
                quantity, W_START, W_END, "telemetry", "ref-" + id);
        return UsageRecord.builder()
                .id(id)
                .tenantId(TENANT)
                .idempotencyKey("key-" + id)
                .payloadDigest(digest)
                .subscriptionId("SUB-1")
                .contractId(CONTRACT_ID.toString())
                .metricCode("CORES")
                .quantity(quantity)
                .unitOfMeasure("CORE")
                .windowStart(W_START)
                .windowEnd(W_END)
                .ingestedAt(FIXED_NOW)
                .sourceSystem("telemetry")
                .sourceReference("ref-" + id)
                .createdAt(FIXED_NOW)
                .createdBy("ingester")
                .readingStatus(status)
                .sourceKind(sourceKind)
                .attestedBy(status == MeterReadingStatus.ATTESTED ? "admin-oid" : null)
                .attestedAt(status == MeterReadingStatus.ATTESTED ? FIXED_NOW : null)
                .attestationMethod(status == MeterReadingStatus.ATTESTED ? "INTERNAL_AUDIT" : null)
                .build();
    }

    private static TrueUpMeterSnapshotReading pinnedRow(UUID snapshotId, UsageRecord r) {
        return TrueUpMeterSnapshotReading.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .snapshotId(snapshotId)
                .usageRecordId(r.getId())
                .pinnedQuantity(r.getQuantity())
                .pinnedStatus(r.getReadingStatus())
                .pinnedDigest(r.getPayloadDigest())
                .createdAt(FIXED_NOW)
                .build();
    }
}
