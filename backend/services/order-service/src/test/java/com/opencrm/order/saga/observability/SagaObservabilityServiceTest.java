package com.opencrm.order.saga.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDashboardResponse;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDetailDto;
import com.opencrm.order.saga.persistence.SagaNotFoundException;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.support.FaultInjectingSagaCommandPort;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("DRG-507: SagaObservabilityService stuck detection, tenant scoping, and BC-20 audited interventions")
class SagaObservabilityServiceTest {

    private static final Instant BASE = Instant.parse("2026-12-09T12:00:00Z");
    private static final String TENANT_A = "tenant-alpha";
    private static final String TENANT_B = "tenant-beta";

    private InMemorySagaRepository repository;
    private FaultInjectingSagaCommandPort commandPort;
    private MutableClock clock;
    private SagaProperties properties;
    private QuoteToRevenueSagaEngine engine;
    private AuditTrailService auditTrailService;
    private SagaObservabilityService observabilityService;

    @BeforeEach
    void setUp() {
        repository = new InMemorySagaRepository();
        commandPort = new FaultInjectingSagaCommandPort();
        clock = new MutableClock(BASE);
        properties = new SagaProperties();
        properties.setStuckAlertAfter(Duration.ofMinutes(15));
        properties.setMaxRetries(1);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        Set<String> claimed = new HashSet<>();
        engine = new QuoteToRevenueSagaEngine(
                repository,
                (ns, key) -> claimed.add(ns + ":" + key),
                commandPort,
                new DefaultContractRequirementPolicy(),
                properties,
                mapper,
                clock
        );
        auditTrailService = mock(AuditTrailService.class);
        when(auditTrailService.append(any())).thenReturn(mock(AuditEntryDto.class));
        observabilityService = new SagaObservabilityService(
                repository, engine, auditTrailService, properties, mapper, clock
        );
    }

    @Test
    @DisplayName("flags non-terminal sagas as stuck strictly after stuckAlertAfter and isolates tenants")
    void flagsStuckSagasAfterThresholdAndIsolatesTenants() {
        SagaInstance activeA = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-A-1", TENANT_A, true), "evt-a1", "cause-a1");
        engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-B-1", TENANT_B, false), "evt-b1", "cause-b1");

        // At 14m59s: not yet stuck
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        SagaDashboardResponse beforeThreshold = observabilityService.listSagas(TENANT_A, null, false);
        assertThat(beforeThreshold.sagas()).hasSize(1);
        assertThat(beforeThreshold.stuckCount()).isZero();
        assertThat(beforeThreshold.inFlightCount()).isEqualTo(1);
        assertThat(beforeThreshold.stuckAlertThresholdSeconds()).isEqualTo(900L);
        assertThat(beforeThreshold.sagas().get(0).stuck()).isFalse();

        // At 15m00s: flagged stuck and visible under stuckOnly=true; tenant B never leaks into tenant A
        clock.advance(Duration.ofSeconds(1));
        SagaDashboardResponse atThreshold = observabilityService.listSagas(TENANT_A, null, true);
        assertThat(atThreshold.sagas()).hasSize(1);
        assertThat(atThreshold.sagas().get(0).id()).isEqualTo(activeA.id());
        assertThat(atThreshold.sagas().get(0).stuck()).isTrue();
        assertThat(atThreshold.sagas().get(0).stuckDurationSeconds()).isEqualTo(900L);
        assertThat(atThreshold.stuckCount()).isEqualTo(1);

        // Cross-tenant detail lookup fails closed with SagaNotFoundException (404)
        assertThatThrownBy(() -> observabilityService.getSagaDetail(TENANT_B, activeA.id()))
                .isInstanceOf(SagaNotFoundException.class);
    }

    @Test
    @DisplayName("manualResume releases held saga, appends step log, and writes BC-20 audit record with operator actor")
    void manualResumeReleasesHoldAndAppendsBc20Audit() {
        SagaInstance saga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-HOLD-1", TENANT_A, false), "evt-hold-1", "cause-hold-1");
        engine.placeHold(saga.id(), TENANT_A, SagaHoldReason.MANUAL, "ops-1", "Waiting on signoff");

        clock.advance(Duration.ofMinutes(20));
        SagaDetailDto resumed = observabilityService.manualResume(
                TENANT_A, saga.id(), "ops-alice-oid", "Legal signoff received");

        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.stuck()).isFalse();
        assertThat(resumed.stepLogs())
                .anyMatch(log -> log.outcome() == SagaStepOutcome.HOLD_RELEASED
                        && "ops-alice-oid".equals(log.actor())
                        && "Legal signoff received".equals(log.reason()));

        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(captor.capture());
        AppendAuditEntryCommand cmd = captor.getValue();
        assertThat(cmd.tenantId()).isEqualTo(TENANT_A);
        assertThat(cmd.aggregateType()).isEqualTo(SagaObservabilityService.AUDIT_AGGREGATE_TYPE);
        assertThat(cmd.aggregateId()).isEqualTo(saga.id().toString());
        assertThat(cmd.principal()).isEqualTo("ops-alice-oid");
        assertThat(cmd.action()).isEqualTo(SagaObservabilityService.ACTION_MANUAL_RESUME);
        assertThat(cmd.details()).contains("\"beforeState\":\"ON_HOLD\"", "\"afterState\":\"RUNNING\"", "Legal signoff received");
    }

    @Test
    @DisplayName("manualResume recovers NEEDS_ATTENTION parked saga and dispatches next attempt")
    void manualResumeRecoversParkedSaga() {
        SagaInstance saga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-PARK-1", TENANT_A, false), "evt-park-1", "cause-park-1");
        // Advance through SUBMIT_ORDER -> CREATE_BILLING_SCHEDULE (PIVOT), then fail PIVOT to park in NEEDS_ATTENTION
        engine.handleReply(SagaStepReply.succeeded(
                saga.id(), TENANT_A, Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.FORWARD, 1, commandPort.latestCommand(saga.id()).commandId(), "c1"));
        engine.handleReply(SagaStepReply.rejected(
                saga.id(), TENANT_A, Q2rSagaStep.CREATE_BILLING_SCHEDULE, SagaStepDirection.FORWARD, 1,
                commandPort.latestCommand(saga.id()).commandId(), false, "Billing outage", "c2"));

        SagaDetailDto parked = observabilityService.getSagaDetail(TENANT_A, saga.id());
        assertThat(parked.state()).isEqualTo(SagaState.NEEDS_ATTENTION);

        int dispatchedBefore = commandPort.dispatches().size();
        SagaDetailDto resumed = observabilityService.manualResume(
                TENANT_A, saga.id(), "ops-bob-oid", "Billing service recovered");

        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.currentStep()).isEqualTo(Q2rSagaStep.CREATE_BILLING_SCHEDULE);
        assertThat(resumed.currentAttempt()).isEqualTo(2);
        assertThat(commandPort.dispatches()).hasSize(dispatchedBefore + 1);
        assertThat(resumed.stepLogs())
                .anyMatch(l -> l.outcome() == SagaStepOutcome.MANUAL_RESUMED && "ops-bob-oid".equals(l.actor()));
    }

    @Test
    @DisplayName("manualCompensate dispatches reverse compensation plan and records BC-20 audit; refuses post-pivot")
    void manualCompensateDispatchesReversePlanAndRefusesPostPivot() {
        SagaInstance saga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-COMP-1", TENANT_A, true), "evt-comp-1", "cause-comp-1");
        engine.handleReply(SagaStepReply.succeeded(
                saga.id(), TENANT_A, Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD, 1, commandPort.latestCommand(saga.id()).commandId(), "c1"));

        SagaDetailDto compensating = observabilityService.manualCompensate(
                TENANT_A, saga.id(), "ops-carol-oid", "Customer rescinded order pre-billing");

        assertThat(compensating.state()).isEqualTo(SagaState.COMPENSATING);
        assertThat(compensating.compensationStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(compensating.stepLogs())
                .anyMatch(l -> l.outcome() == SagaStepOutcome.MANUAL_COMPENSATION_TRIGGERED
                        && "ops-carol-oid".equals(l.actor()));

        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(captor.capture());
        assertThat(captor.getValue().action()).isEqualTo(SagaObservabilityService.ACTION_MANUAL_COMPENSATE);
        assertThat(captor.getValue().principal()).isEqualTo("ops-carol-oid");
        assertThat(captor.getValue().details()).contains("\"afterState\":\"COMPENSATING\"");

        // Post-pivot saga MUST refuse manual compensation (ADR-027 D-01/D-04)
        SagaInstance postPivot = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-PIVOT-1", TENANT_A, false), "evt-pivot-1", "cause-pivot-1");
        engine.handleReply(SagaStepReply.succeeded(
                postPivot.id(), TENANT_A, Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.FORWARD, 1, commandPort.latestCommand(postPivot.id()).commandId(), "c2"));
        engine.handleReply(SagaStepReply.succeeded(
                postPivot.id(), TENANT_A, Q2rSagaStep.CREATE_BILLING_SCHEDULE, SagaStepDirection.FORWARD, 1, commandPort.latestCommand(postPivot.id()).commandId(), "c3"));

        assertThatThrownBy(() -> observabilityService.manualCompensate(
                TENANT_A, postPivot.id(), "ops-carol-oid", "Attempt post-pivot undo"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PIVOT");
    }

    @Test
    @DisplayName("rejects blank reason, blank/automated actor, and blank tenant fail-closed without writing audit")
    void rejectsInvalidInputsFailClosed() {
        SagaInstance saga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-VAL-1", TENANT_A, false), "evt-val-1", "cause-val-1");

        assertThatThrownBy(() -> observabilityService.manualResume(TENANT_A, saga.id(), "ops-1", "   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> observabilityService.manualResume(TENANT_A, saga.id(), "system", "Valid reason"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> observabilityService.listSagas(" ", null, false))
                .isInstanceOf(IllegalArgumentException.class);

        verify(auditTrailService, never()).append(any());
    }
}
