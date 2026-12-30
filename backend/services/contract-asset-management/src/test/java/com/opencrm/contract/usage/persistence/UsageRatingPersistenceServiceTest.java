package com.opencrm.contract.usage.persistence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.UsageIngestedEvent;
import com.opencrm.common.event.dto.UsageRatedEvent;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.usage.ingestion.UsageRecord;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence.PinnedReading;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.OverageRateMode;
import com.opencrm.contract.usage.rating.PinnedRateSchedule;
import com.opencrm.contract.usage.rating.PinnedRateTier;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyRule;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;
import com.opencrm.contract.usage.rating.UsagePeriodRateCalculator;
import com.opencrm.contract.usage.rating.UsageRatingException;
import com.opencrm.contract.usage.rating.UsageTierModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-471 / DRG-569 UsageRatingPersistenceService & single outbox emitters")
class UsageRatingPersistenceServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final Instant NOW = Instant.parse("2026-07-01T10:00:00Z");
    private static final String AUDIT_HASH = "a".repeat(64);

    private UsageRecordRepository usageRepo;
    private RatedUsagePeriodRepository ratedRepo;
    private CapacityTrueUpAssessmentRepository trueUpRepo;
    private OutboxUsageRatedEventPublisher ratedPublisher;
    private AuditTrailService auditTrailService;
    private TrueUpSnapshotEvidenceLoader snapshotLoader;
    private UsageRatingPersistenceService service;

    @BeforeEach
    void setUp() {
        usageRepo = mock(UsageRecordRepository.class);
        ratedRepo = mock(RatedUsagePeriodRepository.class);
        trueUpRepo = mock(CapacityTrueUpAssessmentRepository.class);
        ratedPublisher = mock(OutboxUsageRatedEventPublisher.class);
        auditTrailService = mock(AuditTrailService.class);
        snapshotLoader = mock(TrueUpSnapshotEvidenceLoader.class);
        when(trueUpRepo.findByTenantIdAndSnapshotId(any(), any())).thenReturn(Optional.empty());
        service = new UsageRatingPersistenceService(
                usageRepo, ratedRepo, trueUpRepo, ratedPublisher, auditTrailService,
                snapshotLoader, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static PinnedRateSchedule graduatedSchedule() {
        return new PinnedRateSchedule(
                "sched-uuid-1", 2, "API_CALLS", "USD", UsageTierModel.GRADUATED,
                List.of(
                        new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("100"),
                                new BigDecimal("1.0000"), new BigDecimal("0.00")),
                        new PinnedRateTier(2, new BigDecimal("100"), null,
                                new BigDecimal("0.5000"), new BigDecimal("0.00"))));
    }

    private static UsageRecord record(String qty, String start, String end, boolean late) {
        return UsageRecord.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .idempotencyKey("k-" + UUID.randomUUID())
                .payloadDigest("0".repeat(64))
                .subscriptionId("SUB-1")
                .contractId("CTR-1")
                .metricCode("API_CALLS")
                .quantity(new BigDecimal(qty))
                .unitOfMeasure("CALL")
                .windowStart(Instant.parse(start))
                .windowEnd(Instant.parse(end))
                .ingestedAt(NOW)
                .lateArrival(late)
                .sourceSystem("collector")
                .createdAt(NOW)
                .createdBy("admin")
                .build();
    }

    @Test
    @DisplayName("ratePeriod persists frozen RatedUsagePeriod, emits UsageRatedEvent, and appends BC-20 audit entry")
    void ratePeriodPersistsAuditsAndPublishes() {
        when(ratedRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                eq(TENANT_A), eq("SUB-1"), eq("API_CALLS"),
                eq(LocalDate.of(2026, 6, 1)), eq(LocalDate.of(2026, 6, 30))))
                .thenReturn(Optional.empty());
        when(usageRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                eq(TENANT_A), eq("SUB-1"), eq("API_CALLS"), any(), any()))
                .thenReturn(List.of(
                        record("120.0000", "2026-06-05T00:00:00Z", "2026-06-05T01:00:00Z", false),
                        record("80.0000", "2026-06-20T00:00:00Z", "2026-06-20T01:00:00Z", false)));
        when(auditTrailService.append(any(AppendAuditEntryCommand.class)))
                .thenReturn(AuditEntryDto.builder().entryHash(AUDIT_HASH).build());
        when(ratedRepo.saveAndFlush(any(RatedUsagePeriod.class))).thenAnswer(inv -> inv.getArgument(0));

        RatedUsagePeriodDto dto = service.ratePeriod(TENANT_A, "admin-1", new RateUsagePeriodRequest(
                "SUB-1", "CTR-1", LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30),
                graduatedSchedule(), true));

        // 200 units -> 100 * 1.00 + 100 * 0.50 = 150.00
        assertThat(dto.totalQuantity()).isEqualByComparingTo("200.0000");
        assertThat(dto.ratedAmount()).isEqualByComparingTo("150.00");
        assertThat(dto.frozen()).isTrue();
        assertThat(dto.auditEntryHash()).isEqualTo(AUDIT_HASH);
        assertThat(dto.slices()).hasSize(2);
        assertThat(dto.traceDigest()).matches("^[0-9a-f]{64}$");

        ArgumentCaptor<UsageRatedEvent> eventCaptor = ArgumentCaptor.forClass(UsageRatedEvent.class);
        verify(ratedPublisher).publishRated(eventCaptor.capture());
        assertThat(eventCaptor.getValue().eventType()).isEqualTo("UsageRated");
        assertThat(eventCaptor.getValue().ratedAmount()).isEqualByComparingTo("150.00");
        assertThat(eventCaptor.getValue().traceDigest()).isEqualTo(dto.traceDigest());

        verify(auditTrailService).append(any(AppendAuditEntryCommand.class));
    }

    @Test
    @DisplayName("ratePeriod refuses already-frozen period with 409 PERIOD_FROZEN without writing audit or outbox")
    void ratePeriodRefusesFrozenPeriod() {
        RatedUsagePeriod existing = RatedUsagePeriod.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .subscriptionId("SUB-1")
                .metricCode("API_CALLS")
                .billingPeriodStart(LocalDate.of(2026, 6, 1))
                .billingPeriodEnd(LocalDate.of(2026, 6, 30))
                .frozen(true)
                .build();
        when(ratedRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                eq(TENANT_A), eq("SUB-1"), eq("API_CALLS"),
                eq(LocalDate.of(2026, 6, 1)), eq(LocalDate.of(2026, 6, 30))))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.ratePeriod(TENANT_A, "admin-1", new RateUsagePeriodRequest(
                "SUB-1", "CTR-1", LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30),
                graduatedSchedule(), true)))
                .isInstanceOf(UsageRatingException.class)
                .satisfies(ex -> {
                    UsageRatingException ure = (UsageRatingException) ex;
                    assertThat(ure.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ure.getErrorCode()).isEqualTo(UsageRatingException.PERIOD_FROZEN);
                });

        verify(ratedRepo, never()).saveAndFlush(any());
        verifyNoInteractions(auditTrailService, ratedPublisher);
    }

    @Test
    @DisplayName("evaluateTrueUp persists assessment and appends BC-20 audit entry")
    void evaluateTrueUpPersistsAndAudits() {
        UsageRecord usage = record("135.0000", "2026-06-10T00:00:00Z", "2026-06-10T01:00:00Z", false);
        UUID snapshotId = stubSnapshot("SUB-1", "CTR-1", "API_CALLS", List.of(usage));
        when(auditTrailService.append(any(AppendAuditEntryCommand.class)))
                .thenReturn(AuditEntryDto.builder().entryHash(AUDIT_HASH).build());
        when(trueUpRepo.saveAndFlush(any(CapacityTrueUpAssessment.class))).thenAnswer(inv -> inv.getArgument(0));

        TrueUpPolicyRule rule = new TrueUpPolicyRule(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK,
                9, BigDecimal.ZERO, new BigDecimal("10"), new BigDecimal("5.0000"),
                BackdatingRule.NONE, TrueDownRule.NEVER);

        CapacityTrueUpAssessmentDto dto = service.evaluateTrueUp(TENANT_A, "admin-1", new EvaluateTrueUpRequest(
                "SUB-1", "CTR-1", "API_CALLS", "USD",
                new BigDecimal("100"), LocalDate.of(2026, 7, 1), List.of(rule), false, snapshotId));
        assertThat(dto.snapshotId()).isEqualTo(snapshotId);
        assertThat(dto.snapshotContentHash()).isEqualTo("e".repeat(64));

        // Exceedance 35 -> pack 10 -> 40 units * 5.00 = 200.00
        assertThat(dto.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(dto.roundedOverageUnits()).isEqualByComparingTo("40.0000");
        assertThat(dto.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(dto.overageMultiplier()).isNull();
        assertThat(dto.licenceAmount()).isEqualByComparingTo("200.00");
        assertThat(dto.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(dto.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(dto.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(dto.trueUpAmount()).isEqualByComparingTo("200.00");
        assertThat(dto.auditEntryHash()).isEqualTo(AUDIT_HASH);

        ArgumentCaptor<AppendAuditEntryCommand> auditCaptor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(auditCaptor.capture());
        assertThat(auditCaptor.getValue().details())
                .contains("rateMode=CONTRACTED")
                .contains("licenceAmount=200.00")
                .contains("backdatingAmount=0.00")
                .contains("carryForwardShortfall=0.0000");
    }

    @Test
    @DisplayName("evaluateTrueUp persists P95 / FROM_FIRST_EXCEEDANCE / MULTIPLIER arrears and AT_RENEWAL shortfall")
    void evaluateTrueUpPersistsExtendedV132Semantics() {
        List<UsageRecord> scenario2 = List.of(
                record("60.0000", "2026-01-01T00:00:00Z", "2026-01-31T23:59:59Z", false),
                record("62.0000", "2026-02-01T00:00:00Z", "2026-02-28T23:59:59Z", false),
                record("65.0000", "2026-03-01T00:00:00Z", "2026-03-31T23:59:59Z", false),
                record("68.0000", "2026-04-01T00:00:00Z", "2026-04-30T23:59:59Z", false),
                record("72.0000", "2026-05-01T00:00:00Z", "2026-05-31T23:59:59Z", false),
                record("74.0000", "2026-06-01T00:00:00Z", "2026-06-30T23:59:59Z", false),
                record("77.0000", "2026-07-01T00:00:00Z", "2026-07-31T23:59:59Z", false),
                record("80.0000", "2026-08-01T00:00:00Z", "2026-08-31T23:59:59Z", false),
                record("70.0000", "2026-09-01T00:00:00Z", "2026-09-30T23:59:59Z", false));
        UUID snapshotId = stubSnapshot("SUB-1", "CTR-1", "CORES", scenario2);
        when(auditTrailService.append(any(AppendAuditEntryCommand.class)))
                .thenReturn(AuditEntryDto.builder().entryHash(AUDIT_HASH).build());
        when(trueUpRepo.saveAndFlush(any(CapacityTrueUpAssessment.class))).thenAnswer(inv -> inv.getArgument(0));

        TrueUpPolicyRule p95MultiplierArrears = new TrueUpPolicyRule(
                UUID.randomUUID(), 2, TrueUpPolicyScope.CLAUSE, MeasurementAggregation.P95,
                9, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("2500.0000"),
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.MULTIPLIER, new BigDecimal("1.2500"), null, new BigDecimal("500.0000"), Boolean.TRUE);

        CapacityTrueUpAssessmentDto dto = service.evaluateTrueUp(TENANT_A, "admin-1", new EvaluateTrueUpRequest(
                "SUB-1", "CTR-1", "CORES", "USD",
                new BigDecimal("64"), LocalDate.of(2026, 9, 30), List.of(p95MultiplierArrears), false, snapshotId));

        assertThat(dto.aggregation()).isEqualTo(MeasurementAggregation.P95);
        assertThat(dto.backdatingRule()).isEqualTo(BackdatingRule.FROM_FIRST_EXCEEDANCE);
        assertThat(dto.overageRateMode()).isEqualTo(OverageRateMode.MULTIPLIER);
        assertThat(dto.overageMultiplier()).isEqualByComparingTo("1.2500");
        assertThat(dto.overageUnitRate()).isEqualByComparingTo("3125.0000");
        assertThat(dto.licenceAmount()).isEqualByComparingTo("50000.00");
        assertThat(dto.excessCoreMonths()).isEqualByComparingTo("58.0000");
        assertThat(dto.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(dto.trueUpAmount()).isEqualByComparingTo("52416.67");
        assertThat(dto.carryForwardShortfall()).isEqualByComparingTo("0.0000");

        TrueUpPolicyRule atRenewalShortfall = new TrueUpPolicyRule(
                UUID.randomUUID(), 3, TrueUpPolicyScope.LINE, MeasurementAggregation.PEAK,
                9, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("2500.0000"),
                BackdatingRule.NONE, TrueDownRule.AT_RENEWAL,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);

        CapacityTrueUpAssessmentDto shortfallDto = service.evaluateTrueUp(TENANT_A, "admin-1", new EvaluateTrueUpRequest(
                "SUB-1", "CTR-1", "CORES", "USD",
                new BigDecimal("90"), LocalDate.of(2026, 9, 30), List.of(atRenewalShortfall), false, snapshotId));

        assertThat(shortfallDto.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(shortfallDto.carryForwardShortfall()).isEqualByComparingTo("10.0000");
        assertThat(shortfallDto.trueUpAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("previewTrueUp computes Scenario 2 dry-run deterministically with zero repository or audit writes")
    void previewTrueUpComputesWithZeroWrites() {
        List<UsageRecord> scenario2 = List.of(
                record("60.0000", "2026-01-01T00:00:00Z", "2026-01-31T23:59:59Z", false),
                record("62.0000", "2026-02-01T00:00:00Z", "2026-02-28T23:59:59Z", false),
                record("65.0000", "2026-03-01T00:00:00Z", "2026-03-31T23:59:59Z", false),
                record("68.0000", "2026-04-01T00:00:00Z", "2026-04-30T23:59:59Z", false),
                record("72.0000", "2026-05-01T00:00:00Z", "2026-05-31T23:59:59Z", false),
                record("74.0000", "2026-06-01T00:00:00Z", "2026-06-30T23:59:59Z", false),
                record("77.0000", "2026-07-01T00:00:00Z", "2026-07-31T23:59:59Z", false),
                record("80.0000", "2026-08-01T00:00:00Z", "2026-08-31T23:59:59Z", false),
                record("70.0000", "2026-09-01T00:00:00Z", "2026-09-30T23:59:59Z", false));
        UUID snapshotId = stubSnapshot("SUB-1", "CTR-1", "CORES", scenario2);

        TrueUpPolicyRule rule = new TrueUpPolicyRule(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK,
                9, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("2500.0000"),
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, new BigDecimal("500.0000"), Boolean.TRUE);

        CapacityTrueUpPreviewDto preview = service.previewTrueUp(TENANT_A, new EvaluateTrueUpRequest(
                "SUB-1", "CTR-1", "CORES", "USD",
                new BigDecimal("64"), LocalDate.of(2026, 9, 30), List.of(rule), false, snapshotId));

        assertThat(preview.tenantId()).isEqualTo(TENANT_A);
        assertThat(preview.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(preview.winningScope()).isEqualTo(TrueUpPolicyScope.AGREEMENT);
        assertThat(preview.measuredUsage()).isEqualByComparingTo("80.0000");
        assertThat(preview.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(preview.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(preview.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(preview.excessCoreMonths()).isEqualByComparingTo("58.0000");
        assertThat(preview.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(preview.trueUpAmount()).isEqualByComparingTo("42416.67");
        assertThat(preview.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(preview.traceDigest()).matches("^[0-9a-f]{64}$");

        verifyNoInteractions(trueUpRepo, auditTrailService, ratedPublisher);
    }

    @Test
    @DisplayName("getRatedPeriod returns 404 for cross-tenant or unknown ID")
    void getRatedPeriodCrossTenantNotFound() {
        UUID id = UUID.randomUUID();
        when(ratedRepo.findByIdAndTenantId(id, TENANT_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getRatedPeriod(TENANT_A, id))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("W66.1: ratePeriod persists v2 lossless KWD 12.346, replays persisted legacy v1 KWD at scale-2, and rejects unsupported v3/v2-XAU before DB write")
    void ratePeriodPersistsV2RoundingReplaysLegacyV1KwdAndRejectsUnsupportedCombos() {
        LocalDate start = LocalDate.of(2026, 6, 1);
        LocalDate end = LocalDate.of(2026, 6, 30);

        when(ratedRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                TENANT_A, "SUB-KWD", "API_CALLS", start, end)).thenReturn(Optional.empty());
        when(usageRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                eq(TENANT_A), eq("SUB-KWD"), eq("API_CALLS"), any(), any()))
                .thenReturn(List.of(record("1", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)));
        when(auditTrailService.append(any())).thenReturn(AuditEntryDto.builder().entryHash(AUDIT_HASH).build());
        when(ratedRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        PinnedRateSchedule kwdV2 = new PinnedRateSchedule(
                "sched-kwd-v2", 1, "API_CALLS", "KWD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        RatedUsagePeriodDto kwdDto = service.ratePeriod(TENANT_A, "actor-admin",
                new RateUsagePeriodRequest("SUB-KWD", "CTR-KWD", start, end, kwdV2, true));
        assertThat(kwdDto.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        assertThat(kwdDto.ratedAmount()).isEqualTo(new BigDecimal("12.346"));
        assertThat(kwdDto.ratedAmount().scale()).isEqualTo(3);

        // Persisted legacy v1 KWD schedule replays signed scale-2 cleanly (12.35)
        when(ratedRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                TENANT_A, "SUB-LEGACY-KWD", "API_CALLS", start, end)).thenReturn(Optional.empty());
        when(usageRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                eq(TENANT_A), eq("SUB-LEGACY-KWD"), eq("API_CALLS"), any(), any()))
                .thenReturn(List.of(record("1", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)));
        PinnedRateSchedule legacyKwdV1 = new PinnedRateSchedule(
                "sched-kwd-v1", 1, "API_CALLS", "KWD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        RatedUsagePeriodDto legacyDto = service.ratePeriod(TENANT_A, "actor-admin",
                new RateUsagePeriodRequest("SUB-LEGACY-KWD", "CTR-LEG", start, end, legacyKwdV1, true));
        assertThat(legacyDto.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        assertThat(legacyDto.ratedAmount()).isEqualTo(new BigDecimal("12.35"));
        assertThat(legacyDto.ratedAmount().scale()).isEqualTo(2);

        // Unsupported version (v3) and unsupported v2 currency (XAU) fail closed before persisting or auditing
        when(ratedRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                TENANT_A, "SUB-BAD", "API_CALLS", start, end)).thenReturn(Optional.empty());
        when(usageRepo.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                eq(TENANT_A), eq("SUB-BAD"), eq("API_CALLS"), any(), any()))
                .thenReturn(List.of(record("1", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)));
        PinnedRateSchedule badVersion = new PinnedRateSchedule(
                "sched-bad-v3", 1, "API_CALLS", "USD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                "v3");
        PinnedRateSchedule badXauV2 = new PinnedRateSchedule(
                "sched-bad-xau", 1, "API_CALLS", "XAU", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        for (PinnedRateSchedule invalid : List.of(badVersion, badXauV2)) {
            assertThatThrownBy(() -> service.ratePeriod(TENANT_A, "actor-admin",
                    new RateUsagePeriodRequest("SUB-BAD", "CTR-BAD", start, end, invalid, true)))
                    .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_SCHEDULE);
                    });
        }
        verify(ratedRepo, times(2)).saveAndFlush(any());
        verify(auditTrailService, times(2)).append(any());
    }

    @Test
    @DisplayName("single outbox emitters publish USAGE_INGESTED_V1 and USAGE_RATED_V1 with exact contracts")
    void singleOutboxEmittersUseRegisteredContracts() {
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        OutboxUsageIngestionEventPublisher ingestionEmitter = new OutboxUsageIngestionEventPublisher(outbox);
        OutboxUsageRatedEventPublisher ratedEmitter = new OutboxUsageRatedEventPublisher(outbox);

        UsageIngestedEvent ingested = new UsageIngestedEvent(
                "UsageIngested", 1, "rec-1", "key-1", TENANT_A.toString(), "SUB-1", "CTR-1",
                "API_CALLS", BigDecimal.TEN, "CALL", NOW.minusSeconds(60), NOW, NOW, "collector");
        ingestionEmitter.publishIngested(ingested);
        verify(outbox).publish("UsageRecord", "rec-1", EventContractRegistry.USAGE_INGESTED_V1, ingested);

        UsageRatedEvent rated = new UsageRatedEvent(
                "UsageRated", 1, "rated-1", TENANT_A.toString(), "SUB-1", "CTR-1", "API_CALLS",
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), BigDecimal.TEN, new BigDecimal("10.00"),
                "USD", "GRADUATED", "sched-1", 1, AUDIT_HASH, NOW);
        ratedEmitter.publishRated(rated);
        verify(outbox).publish("RatedUsagePeriod", "rated-1", EventContractRegistry.USAGE_RATED_V1, rated);
    }

    private UUID stubSnapshot(String subscriptionId, String contractId, String metricCode, List<UsageRecord> records) {
        UUID snapshotId = UUID.randomUUID();
        Instant start = records.stream().map(UsageRecord::getWindowStart).min(Instant::compareTo).orElse(NOW);
        Instant end = records.stream().map(UsageRecord::getWindowEnd).max(Instant::compareTo).orElse(NOW.plusSeconds(1));
        List<PinnedReading> readings = records.stream()
                .map(r -> new PinnedReading(
                        r.getId(), r.getQuantity(), MeterReadingStatus.ATTESTED, "a".repeat(64),
                        r.getWindowStart(), r.getWindowEnd(), r.isLateArrival(), null, MeterReadingStatus.ATTESTED))
                .toList();
        TrueUpSnapshotEvidence evidence = new TrueUpSnapshotEvidence(
                snapshotId, TENANT_A, UUID.fromString("11111111-1111-4111-8111-111111111111"),
                subscriptionId, metricCode, start, end, TrueUpSnapshotStatus.FROZEN, "e".repeat(64), false, readings);
        when(snapshotLoader.requireEligible(eq(TENANT_A), eq(snapshotId), eq(subscriptionId), eq(metricCode), eq(contractId)))
                .thenReturn(evidence);
        return snapshotId;
    }
}
