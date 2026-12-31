package com.opencrm.contract.usage.persistence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence.PinnedReading;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyRule;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import com.opencrm.contract.usage.rating.UsageRatingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-570: true-ups price only attested frozen snapshots, pin snapshot id + content hash,
 * reject unattested/unfrozen evidence, and keep original evidence across dispute and correction.
 */
@Tag("unit")
@DisplayName("DRG-570 attested frozen snapshot true-up: 105/113/104, dispute, correction, rejection")
class Drg570AttestedFrozenTrueUpTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant WIN_START = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant WIN_END = Instant.parse("2026-12-01T00:00:00Z");
    private static final LocalDate ASSESS_DATE = LocalDate.of(2026, 12, 1);
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);
    private static final String DIGEST = "c".repeat(64);

    private final Map<UUID, TrueUpSnapshotEvidence> evidenceById = new HashMap<>();
    private final Map<UUID, CapacityTrueUpAssessment> stored = new HashMap<>();
    private UsageRatingPersistenceService service;
    private TrueUpSnapshotEvidenceLoader loader;
    private final Map<UUID, StoredTrueUpTerms> storedTerms = new HashMap<>();

    @BeforeEach
    void setUp() {
        evidenceById.clear();
        stored.clear();
        storedTerms.clear();
        loader = mock(TrueUpSnapshotEvidenceLoader.class);
        when(loader.requireEligible(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            UUID snapshotId = inv.getArgument(1);
            TrueUpSnapshotEvidence evidence = evidenceById.get(snapshotId);
            if (evidence == null) {
                throw new UsageRatingException("missing snapshot", HttpStatus.NOT_FOUND, "SNAPSHOT_NOT_FOUND");
            }
            if (evidence.status() != TrueUpSnapshotStatus.FROZEN) {
                throw new UsageRatingException("unfrozen", HttpStatus.CONFLICT,
                        TrueUpSnapshotEvidenceLoader.SNAPSHOT_NOT_FROZEN);
            }
            if (evidence.hasBlockingDispute()) {
                throw new UsageRatingException("disputed", HttpStatus.CONFLICT,
                        TrueUpSnapshotEvidenceLoader.SNAPSHOT_DISPUTED);
            }
            boolean attested = evidence.readings().stream()
                    .allMatch(r -> r.pinnedStatus() == MeterReadingStatus.ATTESTED);
            if (!attested) {
                throw new UsageRatingException("unattested", HttpStatus.UNPROCESSABLE_CONTENT,
                        TrueUpSnapshotEvidenceLoader.SNAPSHOT_NOT_ATTESTED);
            }
            return evidence;
        });
        when(loader.load(any(), any())).thenAnswer(inv -> evidenceById.get(inv.getArgument(1)));

        CapacityTrueUpAssessmentRepository trueUpRepo = mock(CapacityTrueUpAssessmentRepository.class);
        when(trueUpRepo.saveAndFlush(any(CapacityTrueUpAssessment.class))).thenAnswer(inv -> {
            CapacityTrueUpAssessment entity = inv.getArgument(0);
            stored.put(entity.getId(), entity);
            return entity;
        });
        when(trueUpRepo.findByTenantIdAndSnapshotId(any(), any())).thenAnswer(inv -> stored.values().stream()
                .filter(row -> TENANT.equals(row.getTenantId()) && inv.getArgument(1).equals(row.getSnapshotId()))
                .findFirst());
        when(trueUpRepo.findByIdAndTenantId(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(stored.get(inv.getArgument(0)))
                        .filter(row -> TENANT.equals(row.getTenantId())));

        AuditTrailService audit = mock(AuditTrailService.class);
        when(audit.append(any(AppendAuditEntryCommand.class)))
                .thenReturn(AuditEntryDto.builder().entryHash("d".repeat(64)).build());

        StoredTrueUpTermsLookup termsLookup = (tenantId, snapshotId) -> Optional.ofNullable(storedTerms.get(snapshotId));
        service = new UsageRatingPersistenceService(
                mock(UsageRecordRepository.class),
                mock(RatedUsagePeriodRepository.class),
                trueUpRepo,
                mock(OutboxUsageRatedEventPublisher.class),
                audit,
                loader,
                termsLookup,
                Clock.fixed(Instant.parse("2026-12-13T07:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("new terms default to excess-only: peak 105 costs $0 and peak 113 costs $320 even if excessOnly is false")
    void excessOnly105And113PinSnapshotEvidence() {
        UUID snap105 = UUID.randomUUID();
        UUID snap113 = UUID.randomUUID();
        evidenceById.put(snap105, frozen(snap105, "SUB-105", HASH_A, "105", MeterReadingStatus.ATTESTED, false, UUID.randomUUID(), null));
        evidenceById.put(snap113, frozen(snap113, "SUB-113", HASH_B, "113", MeterReadingStatus.ATTESTED, false, UUID.randomUUID(), null));

        CapacityTrueUpAssessmentDto res105 = service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-105", snap105, excessOnly(), false));
        assertThat(res105.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(res105.measuredUsage()).isEqualByComparingTo("105");
        assertThat(res105.toleranceThreshold()).isEqualByComparingTo("105");
        assertThat(res105.trueUpAmount()).isEqualByComparingTo("0.00");
        assertThat(res105.snapshotId()).isEqualTo(snap105);
        assertThat(res105.snapshotContentHash()).isEqualTo(HASH_A);
        assertThat(res105.snapshotFrozen()).isTrue();

        CapacityTrueUpAssessmentDto res113 = service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-113", snap113, excessOnly(), false));
        assertThat(res113.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(res113.measuredUsage()).isEqualByComparingTo("113");
        assertThat(res113.rawExceedance()).isEqualByComparingTo("8");
        assertThat(res113.roundedOverageUnits()).isEqualByComparingTo("8");
        assertThat(res113.trueUpAmount()).isEqualByComparingTo("320.00");
        assertThat(res113.snapshotId()).isEqualTo(snap113);
        assertThat(res113.snapshotContentHash()).isEqualTo(HASH_B);
    }

    @Test
    @DisplayName("signed cliff peak 113 charges $640; identical retry returns the same assessment; correction to 104 proposes -$640 and leaves original intact")
    void cliff113RetryAndCorrection104PreserveOriginal() {
        UUID originalReading = UUID.randomUUID();
        UUID originalSnap = UUID.randomUUID();
        evidenceById.put(originalSnap, frozen(
                originalSnap, "SUB-CLIFF", HASH_A, "113", MeterReadingStatus.ATTESTED, false, originalReading, null));
        storedTerms.put(originalSnap, new StoredTrueUpTerms(TrueUpPricingMode.CLIFF, "SIGNED-MSA-CLIFF-2024", HASH_A));

        CapacityTrueUpAssessmentDto first = service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-CLIFF", originalSnap, cliff(), true));
        assertThat(first.trueUpAmount()).isEqualByComparingTo("640.00");
        assertThat(first.rawExceedance()).isEqualByComparingTo("13");
        assertThat(first.roundedOverageUnits()).isEqualByComparingTo("16");

        CapacityTrueUpAssessmentDto retry = service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-CLIFF", originalSnap, cliff(), false));
        assertThat(retry.id()).isEqualTo(first.id());
        assertThat(retry.trueUpAmount()).isEqualByComparingTo("640.00");
        assertThat(stored).hasSize(1);

        UUID correctedSnap = UUID.randomUUID();
        evidenceById.put(correctedSnap, frozen(
                correctedSnap, "SUB-CLIFF", HASH_B, "104", MeterReadingStatus.ATTESTED, false,
                UUID.randomUUID(), originalReading));
        storedTerms.put(correctedSnap, new StoredTrueUpTerms(TrueUpPricingMode.CLIFF, "SIGNED-MSA-CLIFF-2024", HASH_B));

        assertThatThrownBy(() -> service.correctTrueUp(TENANT, "admin-1", new CorrectTrueUpRequest(
                first.id(), correctedSnap, "FIN-CORR-1", "admin-1",
                "SUB-CLIFF", CONTRACT.toString(), "CORE", "USD",
                new BigDecimal("100"), ASSESS_DATE, List.of(cliff()), false)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(UsageRatingPersistenceService.UNAUTHORIZED_CORRECTION));

        CapacityTrueUpAssessmentDto revision = service.correctTrueUp(TENANT, "admin-1", new CorrectTrueUpRequest(
                first.id(), correctedSnap, "FIN-CORR-2026-09", "finance-vp",
                "SUB-CLIFF", CONTRACT.toString(), "CORE", "USD",
                new BigDecimal("100"), ASSESS_DATE, List.of(cliff()), false));
        assertThat(revision.parentAssessmentId()).isEqualTo(first.id());
        assertThat(revision.measuredUsage()).isEqualByComparingTo("104");
        assertThat(revision.trueUpAmount()).isEqualByComparingTo("0.00");
        assertThat(revision.deltaAmount()).isEqualByComparingTo("-640.00");
        assertThat(revision.snapshotId()).isEqualTo(correctedSnap);
        assertThat(revision.snapshotContentHash()).isEqualTo(HASH_B);

        CapacityTrueUpAssessment original = stored.get(first.id());
        assertThat(original.getTrueUpAmount()).isEqualByComparingTo("640.00");
        assertThat(original.getSnapshotId()).isEqualTo(originalSnap);
        assertThat(original.getSnapshotContentHash()).isEqualTo(HASH_A);
        assertThat(evidenceById.get(originalSnap).contentHash()).isEqualTo(HASH_A);
        assertThat(evidenceById.get(originalSnap).readings().getFirst().pinnedQuantity())
                .isEqualByComparingTo("113");
    }

    @Test
    @DisplayName("unfrozen, unattested, and disputed snapshots are rejected; original frozen hash survives a dispute")
    void rejectsUnattestedUnfrozenAndDisputedWithoutMutatingOriginal() {
        UUID unfrozen = UUID.randomUUID();
        evidenceById.put(unfrozen, new TrueUpSnapshotEvidence(
                unfrozen, TENANT, CONTRACT, "SUB-OPEN", "CORE", WIN_START, WIN_END,
                TrueUpSnapshotStatus.OPEN, null, false,
                List.of(reading(UUID.randomUUID(), "113", MeterReadingStatus.ATTESTED, null))));
        assertThatThrownBy(() -> service.evaluateTrueUp(TENANT, "admin-1", request("SUB-OPEN", unfrozen, excessOnly(), true)))
                .isInstanceOf(UsageRatingException.class)
                .satisfies(ex -> assertThat(((UsageRatingException) ex).getErrorCode())
                        .isEqualTo(TrueUpSnapshotEvidenceLoader.SNAPSHOT_NOT_FROZEN));

        UUID unattested = UUID.randomUUID();
        evidenceById.put(unattested, frozen(unattested, "SUB-UNATT", HASH_A, "113", MeterReadingStatus.PROVISIONAL, false, UUID.randomUUID(), null));
        assertThatThrownBy(() -> service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-UNATT", unattested, excessOnly(), true)))
                .isInstanceOf(UsageRatingException.class)
                .satisfies(ex -> assertThat(((UsageRatingException) ex).getErrorCode())
                        .isEqualTo(TrueUpSnapshotEvidenceLoader.SNAPSHOT_NOT_ATTESTED));

        UUID disputed = UUID.randomUUID();
        evidenceById.put(disputed, frozen(disputed, "SUB-DISP", HASH_B, "113", MeterReadingStatus.ATTESTED, true, UUID.randomUUID(), null));
        assertThatThrownBy(() -> service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-DISP", disputed, excessOnly(), true)))
                .isInstanceOf(UsageRatingException.class)
                .satisfies(ex -> assertThat(((UsageRatingException) ex).getErrorCode())
                        .isEqualTo(TrueUpSnapshotEvidenceLoader.SNAPSHOT_DISPUTED));
        assertThat(evidenceById.get(disputed).contentHash()).isEqualTo(HASH_B);
        assertThat(evidenceById.get(disputed).status()).isEqualTo(TrueUpSnapshotStatus.FROZEN);
        assertThat(stored).isEmpty();
    }

    @Test
    @DisplayName("correction rejects a currency mismatch and a snapshot that drops an original reading")
    void correctionRequiresParentCurrencyAndFullOriginalEvidence() {
        UUID originalReading = UUID.randomUUID();
        UUID originalSnap = UUID.randomUUID();
        evidenceById.put(originalSnap, frozen(
                originalSnap, "SUB-CORR", HASH_A, "113", MeterReadingStatus.ATTESTED, false, originalReading, null));
        CapacityTrueUpAssessmentDto first = service.evaluateTrueUp(
                TENANT, "admin-1", request("SUB-CORR", originalSnap, excessOnly(), false));

        UUID correctedSnap = UUID.randomUUID();
        evidenceById.put(correctedSnap, frozen(
                correctedSnap, "SUB-CORR", HASH_B, "104", MeterReadingStatus.ATTESTED, false,
                UUID.randomUUID(), originalReading));
        assertThatThrownBy(() -> service.correctTrueUp(TENANT, "admin-1", new CorrectTrueUpRequest(
                first.id(), correctedSnap, "FIN-CORR-EUR", "finance-vp",
                "SUB-CORR", CONTRACT.toString(), "CORE", "EUR",
                new BigDecimal("100"), ASSESS_DATE, List.of(excessOnly()), false)))
                .isInstanceOf(UsageRatingException.class)
                .hasMessageContaining("currency");

        UUID droppedSnap = UUID.randomUUID();
        evidenceById.put(droppedSnap, frozen(
                droppedSnap, "SUB-CORR", HASH_B, "104", MeterReadingStatus.ATTESTED, false,
                UUID.randomUUID(), null));
        assertThatThrownBy(() -> service.correctTrueUp(TENANT, "admin-1", new CorrectTrueUpRequest(
                first.id(), droppedSnap, "FIN-CORR-DROP", "finance-vp",
                "SUB-CORR", CONTRACT.toString(), "CORE", "USD",
                new BigDecimal("100"), ASSESS_DATE, List.of(excessOnly()), false)))
                .isInstanceOf(UsageRatingException.class)
                .hasMessageContaining("retain or replace");
        assertThat(stored.get(first.id()).getTrueUpAmount()).isEqualByComparingTo("320.00");
        assertThat(evidenceById.get(originalSnap).contentHash()).isEqualTo(HASH_A);
    }

    private EvaluateTrueUpRequest request(
            String subscriptionId, UUID snapshotId, TrueUpPolicyRule rule, boolean excessOnly) {
        return new EvaluateTrueUpRequest(
                subscriptionId, CONTRACT.toString(), "CORE", "USD",
                new BigDecimal("100"), ASSESS_DATE, List.of(rule), false, snapshotId, excessOnly);
    }

    private TrueUpPolicyRule excessOnly() {
        return new TrueUpPolicyRule(
                UUID.randomUUID(), 2, TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK,
                9, new BigDecimal("5"), new BigDecimal("8"), new BigDecimal("40.00"),
                BackdatingRule.NONE, TrueDownRule.NEVER);
    }

    private TrueUpPolicyRule cliff() {
        return excessOnly();
    }

    private TrueUpSnapshotEvidence frozen(
            UUID snapshotId, String subscriptionId, String hash, String qty, MeterReadingStatus status,
            boolean disputed, UUID readingId, UUID supersedes) {
        return new TrueUpSnapshotEvidence(
                snapshotId, TENANT, CONTRACT, subscriptionId,
                "CORE", WIN_START, WIN_END, TrueUpSnapshotStatus.FROZEN, hash, disputed,
                List.of(reading(readingId, qty, status, supersedes)));
    }

    private PinnedReading reading(UUID id, String qty, MeterReadingStatus status, UUID supersedes) {
        return new PinnedReading(
                id, new BigDecimal(qty), status, DIGEST, WIN_START, WIN_END, false, supersedes, status);
    }
}
