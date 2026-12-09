package com.opencrm.contract.usage.ingestion;

import com.opencrm.common.event.dto.UsageIngestedEvent;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-557 & DRG-470 UsageIngestionService, UsagePayloadDigest, and event-port seam")
class UsageIngestionServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
    private static final Instant WIN_START = Instant.parse("2026-06-15T00:00:00Z");
    private static final Instant WIN_END = Instant.parse("2026-06-15T01:00:00Z");

    private MeterDefinitionRepository meterRepo;
    private UsageRecordRepository usageRepo;
    private UsageIngestionEventPort eventPort;
    private UsageIngestionService service;

    @BeforeEach
    void setUp() {
        meterRepo = mock(MeterDefinitionRepository.class);
        usageRepo = mock(UsageRecordRepository.class);
        eventPort = mock(UsageIngestionEventPort.class);
        service = new UsageIngestionService(meterRepo, usageRepo, eventPort, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private MeterDefinition activeMeter(int graceHours) {
        return MeterDefinition.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .metricCode("API_CALLS")
                .metricCategory(MeterCategory.API_CALL)
                .displayName("API Calls")
                .unitOfMeasure("CALL")
                .lateArrivalGraceHours(graceHours)
                .active(true)
                .createdAt(NOW)
                .createdBy("admin")
                .build();
    }

    @Test
    @DisplayName("UsagePayloadDigest is deterministic across BigDecimal trailing zeros and sensitive to every field")
    void digestDeterminismAndSensitivity() {
        String d1 = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END, "telemetry", "ref-1");
        String d2 = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100.0000"), WIN_START, WIN_END, "telemetry", "ref-1");
        assertThat(d1).matches("^[0-9a-f]{64}$").isEqualTo(d2);

        String diffQty = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100.0001"), WIN_START, WIN_END, "telemetry", "ref-1");
        String diffWindow = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END.plusSeconds(1), "telemetry", "ref-1");
        String diffSource = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END, "billing", "ref-1");

        assertThat(d1).isNotEqualTo(diffQty).isNotEqualTo(diffWindow).isNotEqualTo(diffSource);
    }

    @Test
    @DisplayName("initial ingest persists reading and emits one UsageIngestedEvent; matching retry replays with zero extra writes or events")
    void ingestThenIdempotentReplay() {
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "API_CALLS")).thenReturn(Optional.of(activeMeter(24)));
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-1")).thenReturn(Optional.empty());
        when(usageRepo.saveAndFlush(any(UsageRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        IngestUsageRequest req = new IngestUsageRequest(
                "idem-1", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("250.5"), null, WIN_START, WIN_END, "gateway-meter", "evt-42", null);

        IngestUsageOutcome first = service.ingest(TENANT_A, "admin-1", req);
        assertThat(first.created()).isTrue();
        assertThat(first.record().replayed()).isFalse();
        assertThat(first.record().unitOfMeasure()).isEqualTo("CALL");
        assertThat(first.record().lateArrival()).isFalse();
        assertThat(first.record().windowStart()).isEqualTo(WIN_START);
        assertThat(first.record().windowEnd()).isEqualTo(WIN_END);
        assertThat(first.record().ingestedAt()).isEqualTo(NOW);

        ArgumentCaptor<UsageIngestedEvent> eventCaptor = ArgumentCaptor.forClass(UsageIngestedEvent.class);
        verify(eventPort, times(1)).publishIngested(eventCaptor.capture());
        UsageIngestedEvent published = eventCaptor.getValue();
        assertThat(published.eventType()).isEqualTo("UsageIngested");
        assertThat(published.eventVersion()).isEqualTo(1);
        assertThat(published.usageRecordId()).isEqualTo(first.record().id().toString());
        assertThat(published.idempotencyKey()).isEqualTo("idem-1");
        assertThat(published.tenantId()).isEqualTo(TENANT_A.toString());
        assertThat(published.subscriptionId()).isEqualTo("SUB-100");
        assertThat(published.quantity()).isEqualTo(new BigDecimal("250.5000"));
        assertThat(published.windowStart()).isEqualTo(WIN_START);
        assertThat(published.windowEnd()).isEqualTo(WIN_END);

        // Replay with equivalent quantity "250.5000" -> returns replayed=true, created=false, no second event
        UsageRecord persisted = UsageRecord.builder()
                .id(first.record().id())
                .tenantId(TENANT_A)
                .idempotencyKey("idem-1")
                .payloadDigest(first.record().payloadDigest())
                .subscriptionId("SUB-100")
                .contractId("CTR-10")
                .metricCode("API_CALLS")
                .quantity(new BigDecimal("250.5000"))
                .unitOfMeasure("CALL")
                .windowStart(WIN_START)
                .windowEnd(WIN_END)
                .ingestedAt(NOW)
                .lateArrival(false)
                .sourceSystem("gateway-meter")
                .sourceReference("evt-42")
                .createdAt(NOW)
                .createdBy("admin-1")
                .build();
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-1")).thenReturn(Optional.of(persisted));

        IngestUsageRequest replayReq = new IngestUsageRequest(
                "idem-1", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("250.5000"), null, WIN_START, WIN_END, "gateway-meter", "evt-42", null);
        IngestUsageOutcome second = service.ingest(TENANT_A, "admin-1", replayReq);

        assertThat(second.created()).isFalse();
        assertThat(second.record().replayed()).isTrue();
        assertThat(second.record().id()).isEqualTo(first.record().id());
        verify(usageRepo, times(1)).saveAndFlush(any());
        verify(eventPort, times(1)).publishIngested(any());
    }

    @Test
    @DisplayName("duplicate idempotencyKey with different payload rejects with 409 IDEMPOTENCY_CONFLICT and emits no event")
    void idempotencyConflictOnDigestMismatch() {
        String existingDigest = UsagePayloadDigest.compute(TENANT_A, "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END, "gateway-meter", "evt-1");
        UsageRecord existing = UsageRecord.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .idempotencyKey("idem-conflict")
                .payloadDigest(existingDigest)
                .subscriptionId("SUB-100")
                .metricCode("API_CALLS")
                .quantity(new BigDecimal("100.0000"))
                .unitOfMeasure("CALL")
                .windowStart(WIN_START)
                .windowEnd(WIN_END)
                .ingestedAt(NOW)
                .sourceSystem("gateway-meter")
                .createdAt(NOW)
                .createdBy("admin")
                .build();
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-conflict")).thenReturn(Optional.of(existing));

        IngestUsageRequest mutated = new IngestUsageRequest(
                "idem-conflict", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("999"), null, WIN_START, WIN_END, "gateway-meter", "evt-1", null);

        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", mutated))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.IDEMPOTENCY_CONFLICT);
                });
        verify(usageRepo, never()).saveAndFlush(any());
        verifyNoInteractions(eventPort);
    }

    @Test
    @DisplayName("late-arriving usage preserves true windowStart/windowEnd and sets lateArrival=true without re-dating to ingestedAt")
    void lateArrivalPreservesTrueWindow() {
        Instant oldStart = Instant.parse("2026-06-10T00:00:00Z");
        Instant oldEnd = Instant.parse("2026-06-10T01:00:00Z");
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "API_CALLS")).thenReturn(Optional.of(activeMeter(24)));
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-late")).thenReturn(Optional.empty());
        when(usageRepo.saveAndFlush(any(UsageRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        IngestUsageRequest lateReq = new IngestUsageRequest(
                "idem-late", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("75"), "CALL", oldStart, oldEnd, "batch-import", "file-7", null);

        IngestUsageOutcome outcome = service.ingest(TENANT_A, "admin", lateReq);
        assertThat(outcome.created()).isTrue();
        assertThat(outcome.record().lateArrival()).isTrue();
        assertThat(outcome.record().windowStart()).isEqualTo(oldStart);
        assertThat(outcome.record().windowEnd()).isEqualTo(oldEnd);
        assertThat(outcome.record().ingestedAt()).isEqualTo(NOW);
        assertThat(outcome.record().windowEnd()).isBefore(outcome.record().ingestedAt());
    }

    @Test
    @DisplayName("rejects unknown/inactive meter, negative quantity, invalid window, and duplicate meterCode")
    void validationAndDuplicateMeterChecks() {
        // Unknown meter -> 400 UNKNOWN_METER_DEFINITION
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "UNKNOWN")).thenReturn(Optional.empty());
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "k1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", new IngestUsageRequest(
                "k1", "SUB-1", null, "UNKNOWN", BigDecimal.TEN, null, WIN_START, WIN_END, "src", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.UNKNOWN_METER_DEFINITION);
                });

        // Inactive meter -> 400 UNKNOWN_METER_DEFINITION
        MeterDefinition inactive = MeterDefinition.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).metricCode("OLD_METER")
                .metricCategory(MeterCategory.OTHER).displayName("Old").unitOfMeasure("U")
                .active(false).createdAt(NOW).createdBy("admin").build();
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "OLD_METER")).thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", new IngestUsageRequest(
                "k2", "SUB-1", null, "OLD_METER", BigDecimal.TEN, null, WIN_START, WIN_END, "src", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(UsageIngestionService.UNKNOWN_METER_DEFINITION));

        // Negative quantity -> 400 INVALID_USAGE_QUANTITY
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", new IngestUsageRequest(
                "k3", "SUB-1", null, "API_CALLS", new BigDecimal("-1"), null, WIN_START, WIN_END, "src", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(UsageIngestionService.INVALID_USAGE_QUANTITY));

        // windowEnd <= windowStart -> 400 INVALID_USAGE_WINDOW
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", new IngestUsageRequest(
                "k4", "SUB-1", null, "API_CALLS", BigDecimal.ONE, null, WIN_END, WIN_START, "src", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(UsageIngestionService.INVALID_USAGE_WINDOW));

        // Duplicate meterCode -> 409 METER_CODE_EXISTS
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "API_CALLS")).thenReturn(Optional.of(activeMeter(24)));
        assertThatThrownBy(() -> service.createMeter(TENANT_A, "admin", new CreateMeterDefinitionRequest(
                "API_CALLS", MeterCategory.API_CALL, "API Calls", "CALL", 24, true, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.METER_CODE_EXISTS);
                });
    }

    @Test
    @DisplayName("UsageIngestionConfiguration provides LoggingUsageIngestionEventPort by default and yields to custom beans")
    void conditionalEventPortSeam() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(UsageIngestionConfiguration.class);

        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(UsageIngestionEventPort.class);
            assertThat(ctx.getBean(UsageIngestionEventPort.class)).isInstanceOf(LoggingUsageIngestionEventPort.class);
        });

        UsageIngestionEventPort custom = event -> {};
        runner.withBean(UsageIngestionEventPort.class, () -> custom).run(ctx -> {
            assertThat(ctx).hasSingleBean(UsageIngestionEventPort.class);
            assertThat(ctx.getBean(UsageIngestionEventPort.class)).isSameAs(custom);
        });
    }

    @Test
    @DisplayName("DRG-1019: rejects mismatched unitOfMeasure fail-closed against meter canonical unit")
    void rejectsMismatchedUnitOfMeasure() {
        MeterDefinition tbMeter = MeterDefinition.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).metricCode("STORAGE_TB")
                .metricCategory(MeterCategory.TB).displayName("Storage TB")
                .unitOfMeasure("TB").lateArrivalGraceHours(24).active(true)
                .createdAt(NOW).createdBy("admin").build();
        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "STORAGE_TB")).thenReturn(Optional.of(tbMeter));
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-bad-unit")).thenReturn(Optional.empty());

        IngestUsageRequest badUnitReq = new IngestUsageRequest(
                "idem-bad-unit", "SUB-100", "CTR-10", "STORAGE_TB",
                new BigDecimal("1000"), "GB", WIN_START, WIN_END, "telemetry", "ref-1", false);

        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", badUnitReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo("UNIT_OF_MEASURE_MISMATCH");
                });
        verify(usageRepo, never()).saveAndFlush(any());
        verifyNoInteractions(eventPort);
    }

    @Test
    @DisplayName("DRG-1019: digest prevents '|' delimiter collisions and distinguishes changed unitOfMeasure or caller lateArrival")
    void digestUnambiguousAndCoversUnitAndLateArrival() {
        String dA = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END, "meter|batch", "x");
        String dB = UsagePayloadDigest.compute(TENANT_A, "SUB-1", "CTR-1", "API_CALLS",
                new BigDecimal("100"), WIN_START, WIN_END, "meter", "batch|x");
        assertThat(dA).isNotEqualTo(dB);

        when(meterRepo.findByTenantIdAndMetricCode(TENANT_A, "API_CALLS")).thenReturn(Optional.of(activeMeter(24)));
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-late-flip")).thenReturn(Optional.empty());
        when(usageRepo.saveAndFlush(any(UsageRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        IngestUsageRequest firstReq = new IngestUsageRequest(
                "idem-late-flip", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("100"), "CALL", WIN_START, WIN_END, "telemetry", "ref-1", false);
        IngestUsageOutcome first = service.ingest(TENANT_A, "admin", firstReq);

        UsageRecord stored = UsageRecord.builder()
                .id(first.record().id()).tenantId(TENANT_A).idempotencyKey("idem-late-flip")
                .payloadDigest(first.record().payloadDigest()).subscriptionId("SUB-100").contractId("CTR-10")
                .metricCode("API_CALLS").quantity(new BigDecimal("100.0000")).unitOfMeasure("CALL")
                .windowStart(WIN_START).windowEnd(WIN_END).ingestedAt(NOW).lateArrival(false)
                .sourceSystem("telemetry").sourceReference("ref-1").createdAt(NOW).createdBy("admin").build();
        when(usageRepo.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-late-flip")).thenReturn(Optional.of(stored));

        IngestUsageRequest flippedLate = new IngestUsageRequest(
                "idem-late-flip", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("100"), "CALL", WIN_START, WIN_END, "telemetry", "ref-1", true);
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", flippedLate))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.IDEMPOTENCY_CONFLICT);
                });

        IngestUsageRequest flippedUnit = new IngestUsageRequest(
                "idem-late-flip", "SUB-100", "CTR-10", "API_CALLS",
                new BigDecimal("100"), "GB", WIN_START, WIN_END, "telemetry", "ref-1", false);
        assertThatThrownBy(() -> service.ingest(TENANT_A, "admin", flippedUnit))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.IDEMPOTENCY_CONFLICT);
                });

        // Identical retry at a later clock time (past grace window) still replays cleanly
        UsageIngestionService laterClockService = new UsageIngestionService(
                meterRepo, usageRepo, eventPort, Clock.fixed(NOW.plusSeconds(48 * 3600L), ZoneOffset.UTC));
        IngestUsageOutcome replayed = laterClockService.ingest(TENANT_A, "admin", firstReq);
        assertThat(replayed.created()).isFalse();
        assertThat(replayed.record().replayed()).isTrue();
    }
}
