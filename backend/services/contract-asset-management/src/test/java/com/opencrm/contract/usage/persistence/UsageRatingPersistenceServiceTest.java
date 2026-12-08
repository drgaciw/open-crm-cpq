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
import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.PinnedRateSchedule;
import com.opencrm.contract.usage.rating.PinnedRateTier;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyRule;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;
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
    private UsageRatingPersistenceService service;

    @BeforeEach
    void setUp() {
        usageRepo = mock(UsageRecordRepository.class);
        ratedRepo = mock(RatedUsagePeriodRepository.class);
        trueUpRepo = mock(CapacityTrueUpAssessmentRepository.class);
        ratedPublisher = mock(OutboxUsageRatedEventPublisher.class);
        auditTrailService = mock(AuditTrailService.class);
        service = new UsageRatingPersistenceService(
                usageRepo, ratedRepo, trueUpRepo, ratedPublisher, auditTrailService,
                Clock.fixed(NOW, ZoneOffset.UTC));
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
        when(usageRepo.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByWindowStartAscIdAsc(
                TENANT_A, "SUB-1", "API_CALLS"))
                .thenReturn(List.of(record("135.0000", "2026-06-10T00:00:00Z", "2026-06-10T01:00:00Z", false)));
        when(auditTrailService.append(any(AppendAuditEntryCommand.class)))
                .thenReturn(AuditEntryDto.builder().entryHash(AUDIT_HASH).build());
        when(trueUpRepo.saveAndFlush(any(CapacityTrueUpAssessment.class))).thenAnswer(inv -> inv.getArgument(0));

        TrueUpPolicyRule rule = new TrueUpPolicyRule(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK,
                9, BigDecimal.ZERO, new BigDecimal("10"), new BigDecimal("5.0000"),
                BackdatingRule.NONE, TrueDownRule.NEVER);

        CapacityTrueUpAssessmentDto dto = service.evaluateTrueUp(TENANT_A, "admin-1", new EvaluateTrueUpRequest(
                "SUB-1", "CTR-1", "API_CALLS", "USD",
                new BigDecimal("100"), LocalDate.of(2026, 7, 1), List.of(rule), false));

        // Exceedance 35 -> pack 10 -> 40 units * 5.00 = 200.00
        assertThat(dto.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(dto.roundedOverageUnits()).isEqualByComparingTo("40.0000");
        assertThat(dto.trueUpAmount()).isEqualByComparingTo("200.00");
        assertThat(dto.auditEntryHash()).isEqualTo(AUDIT_HASH);
        verify(auditTrailService).append(any(AppendAuditEntryCommand.class));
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
}
