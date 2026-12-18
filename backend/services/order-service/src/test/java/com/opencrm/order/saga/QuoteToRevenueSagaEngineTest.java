package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.licence.LicenceDeterminationRepository;
import com.opencrm.order.licence.LicenceDeterminationStatus;
import com.opencrm.order.licence.LicenseDeterminationService;
import com.opencrm.order.licence.OrderLicenceDetermination;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteAcceptedSagaListener;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.engine.SagaDeadlineSweeper;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaCommand;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.model.StepClass;
import com.opencrm.order.saga.persistence.SagaOptimisticLockException;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.persistence.SagaTenantMismatchException;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.saga.support.FaultInjectingSagaCommandPort;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Docker-free unit tests covering DRG-505 Q2R state machine transitions, duplicate/stale reply idempotency,
 * timeout & reverse compensation per step class, holds, optimistic locking, tenant isolation, and Kafka listener parsing.
 */
@DisplayName("DRG-505: QuoteToRevenueSagaEngine state machine, idempotency, timeouts, holds & isolation")
class QuoteToRevenueSagaEngineTest {

    private static final Instant START_TIME = Instant.parse("2026-12-07T12:00:00Z");

    private InMemorySagaRepository repository;
    private Set<String> claimedKeys;
    private SagaInboxClaimer inboxClaimer;
    private FaultInjectingSagaCommandPort commandPort;
    private SagaProperties properties;
    private MutableClock clock;
    private ObjectMapper objectMapper;
    private QuoteToRevenueSagaEngine engine;
    private SagaDeadlineSweeper sweeper;

    @BeforeEach
    void setUp() {
        repository = new InMemorySagaRepository();
        claimedKeys = ConcurrentHashMap.newKeySet();
        inboxClaimer = (namespace, key) -> claimedKeys.add(namespace + "::" + key);
        commandPort = new FaultInjectingSagaCommandPort();
        properties = new SagaProperties();
        properties.setMaxRetries(1);
        properties.setInitialBackoff(Duration.ofSeconds(10));
        properties.setBackoffMultiplier(2.0);
        properties.setMaxBackoff(Duration.ofMinutes(1));
        properties.getStepDeadlines().put(Q2rSagaStep.CREATE_CONTRACT.name(), Duration.ofMinutes(15));
        properties.getStepDeadlines().put(Q2rSagaStep.SUBMIT_ORDER.name(), Duration.ofMinutes(30));
        properties.getStepDeadlines().put(Q2rSagaStep.CREATE_BILLING_SCHEDULE.name(), Duration.ofMinutes(30));
        properties.getStepDeadlines().put(Q2rSagaStep.IDENTIFY_OBLIGATIONS.name(), Duration.ofMinutes(30));
        clock = new MutableClock(START_TIME);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        engine = new QuoteToRevenueSagaEngine(
                repository,
                inboxClaimer,
                commandPort,
                new DefaultContractRequirementPolicy(),
                properties,
                objectMapper,
                clock
        );
        sweeper = new SagaDeadlineSweeper(repository, engine, properties, clock);
    }

    @Test
    @DisplayName("happy path (contract required): executes all 4 steps in order, propagates quoteId correlation, ends COMPLETED")
    void happyPathWithContract() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-100", "tenant-a", true);
        SagaInstance started = engine.startFromQuoteAccepted(event, "evt-100", "evt-100");

        assertThat(started.state()).isEqualTo(SagaState.RUNNING);
        assertThat(started.currentStep()).isEqualTo(Q2rSagaStep.CREATE_CONTRACT);
        assertThat(started.currentAttempt()).isEqualTo(1);
        assertThat(started.correlationId()).isEqualTo("quote-100");
        assertThat(started.tenantId()).isEqualTo("tenant-a");

        SagaInstance state = started;
        for (Q2rSagaStep expectedStep : Q2rSagaStep.values()) {
            SagaCommand cmd = commandPort.latestCommand(started.id());
            assertThat(cmd.step()).isEqualTo(expectedStep);
            assertThat(cmd.direction()).isEqualTo(SagaStepDirection.FORWARD);
            assertThat(cmd.commandName()).isEqualTo(expectedStep.forwardCommand());
            state = engine.handleReply(SagaStepReply.succeeded(
                    started.id(), "tenant-a", expectedStep, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "reply-" + expectedStep.name()));
        }

        assertThat(state.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(state.currentStep()).isNull();
        assertThat(state.deadlineAt()).isNull();
        assertThat(state.completedAt()).isNotNull();
        assertThat(state.completedSteps()).containsExactly(
                Q2rSagaStep.CREATE_CONTRACT,
                Q2rSagaStep.SUBMIT_ORDER,
                Q2rSagaStep.CREATE_BILLING_SCHEDULE,
                Q2rSagaStep.IDENTIFY_OBLIGATIONS
        );
        assertThat(commandPort.forwardCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS");
        assertThat(commandPort.dispatches())
                .allSatisfy(d -> assertThat(d.activeCorrelation().correlationId()).isEqualTo("quote-100"));
    }

    @Test
    @DisplayName("happy path (standard terms): skips CREATE_CONTRACT and completes SUBMIT_ORDER -> CREATE_BILLING_SCHEDULE -> IDENTIFY_OBLIGATIONS")
    void happyPathStandardTermsSkipsContract() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-std-1", "tenant-a", false);
        SagaInstance started = engine.startFromQuoteAccepted(event, "evt-std-1", "evt-std-1");

        assertThat(started.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(started.skippedSteps()).containsExactly(Q2rSagaStep.CREATE_CONTRACT);

        List<SagaStepLogEntry> initialLogs = repository.findStepLogsBySagaId(started.id());
        assertThat(initialLogs)
                .anySatisfy(log -> {
                    assertThat(log.step()).isEqualTo(Q2rSagaStep.CREATE_CONTRACT);
                    assertThat(log.outcome()).isEqualTo(SagaStepOutcome.SKIPPED);
                });

        SagaInstance state = started;
        for (Q2rSagaStep expected : List.of(
                Q2rSagaStep.SUBMIT_ORDER, Q2rSagaStep.CREATE_BILLING_SCHEDULE, Q2rSagaStep.IDENTIFY_OBLIGATIONS)) {
            SagaCommand cmd = commandPort.latestCommand(started.id());
            assertThat(cmd.step()).isEqualTo(expected);
            state = engine.handleReply(SagaStepReply.succeeded(
                    started.id(), "tenant-a", expected, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "reply-" + expected.name()));
        }

        assertThat(state.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(commandPort.forwardCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS");
    }

    @Test
    @DisplayName("ADR-024 D-04: QuoteAccepted with null lineItems is placed ON_HOLD (MISSING_SOURCE_DATA) and resumed on re-emit")
    void nullLineItemsPlacedOnHoldAndResumedOnRepair() {
        QuoteAcceptedEvent missingLines = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-legacy-1", "tenant-a");
        SagaInstance held = engine.startFromQuoteAccepted(missingLines, "evt-legacy-1", "evt-legacy-1");

        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(held.preHoldState()).isEqualTo(SagaState.RUNNING);
        assertThat(held.deadlineAt()).isNull();
        assertThat(commandPort.commandsForSaga(held.id())).isEmpty();

        // Re-emit with lineItems repairs the missing source data and starts SUBMIT_ORDER
        QuoteAcceptedEvent repaired = SagaTestFixtures.quoteAccepted("quote-legacy-1", "tenant-a", false);
        SagaInstance resumed = engine.startFromQuoteAccepted(repaired, "evt-legacy-2", "evt-legacy-2");

        assertThat(resumed.id()).isEqualTo(held.id());
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.holdReason()).isNull();
        assertThat(resumed.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(held.id())).hasSize(1);
    }

    @Test
    @DisplayName("duplicate QuoteAccepted (same or different eventId), duplicate replies, and stale replies never duplicate commands")
    void duplicateDeliveriesAndStaleRepliesAreIdempotent() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-dup-1", "tenant-a", true);
        SagaInstance first = engine.startFromQuoteAccepted(event, "evt-dup-1", "evt-dup-1");

        // Duplicate with same eventId (Kafka redelivery)
        SagaInstance dup1 = engine.startFromQuoteAccepted(event, "evt-dup-1", "evt-dup-1");
        // Duplicate with different eventId (producer re-send)
        SagaInstance dup2 = engine.startFromQuoteAccepted(event, "evt-dup-2", "evt-dup-2");

        assertThat(dup1.id()).isEqualTo(first.id());
        assertThat(dup2.id()).isEqualTo(first.id());
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(1);

        // Retryable rejection schedules attempt 2 with durable retryReadyAt backoff (NOT dispatched synchronously)
        SagaCommand attempt1Cmd = commandPort.latestCommand(first.id());
        SagaInstance afterRetry = engine.handleReply(SagaStepReply.rejected(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, attempt1Cmd.commandId(), true, "Transient failure", "reply-rej-1"));
        assertThat(afterRetry.currentAttempt()).isEqualTo(2);
        assertThat(afterRetry.deadlineAt()).isNull();
        assertThat(afterRetry.retryReadyAt()).isEqualTo(START_TIME.plusSeconds(10));
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(1);

        // Sweeping before retryReadyAt expires does NOT dispatch attempt 2
        clock.advance(Duration.ofSeconds(9));
        assertThat(sweeper.sweepDueDeadlines()).isEmpty();
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(1);

        // Once backoff elapses, sweeper dispatches attempt 2
        clock.advance(Duration.ofSeconds(1));
        List<SagaInstance> dispatched = sweeper.sweepDueRetries();
        assertThat(dispatched).hasSize(1);
        assertThat(dispatched.get(0).retryReadyAt()).isNull();
        assertThat(dispatched.get(0).deadlineAt()).isEqualTo(clock.instant().plus(properties.deadlineFor(Q2rSagaStep.CREATE_CONTRACT)));
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(2);

        // Duplicate of attempt 1 rejection is ignored
        engine.handleReply(SagaStepReply.rejected(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, attempt1Cmd.commandId(), true, "Transient failure", "reply-rej-1"));
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(2);

        // Stale reply for an attempt that never matched currentAttempt (attempt 99 or earlier attempt) is ignored
        SagaCommand attempt2Cmd = commandPort.latestCommand(first.id());
        SagaInstance advanced = engine.handleReply(SagaStepReply.succeeded(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                2, attempt2Cmd.commandId(), "reply-ok-2"));
        assertThat(advanced.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);

        // Duplicate reply for attempt 2 is ignored
        SagaInstance dupReply = engine.handleReply(SagaStepReply.succeeded(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                2, attempt2Cmd.commandId(), "reply-ok-2"));
        assertThat(dupReply.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.forwardCommandsForSaga(first.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CREATE_CONTRACT", "CREATE_CONTRACT", "SUBMIT_ORDER");

        // Stale reply for already-completed step CREATE_CONTRACT attempt 3 (not in inbox yet, but stale step)
        SagaInstance staleStepReply = engine.handleReply(SagaStepReply.succeeded(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                3, UUID.randomUUID(), "reply-stale"));
        assertThat(staleStepReply.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.forwardCommandsForSaga(first.id())).hasSize(3);
    }

    @ParameterizedTest
    @EnumSource(Q2rSagaStep.class)
    @DisplayName("parameterized timeout at every step proves ADR-027 compensation (COMPENSATABLE) or parking (PIVOT/RETRIABLE)")
    void timeoutAtEveryStepHonorsStepClass(Q2rSagaStep targetTimeoutStep) {
        properties.setMaxRetries(0); // expire on first deadline for crisp per-step verification
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-to-" + targetTimeoutStep.name(), "tenant-a", true);
        SagaInstance saga = engine.startFromQuoteAccepted(event, "evt-" + targetTimeoutStep.name(), "evt-" + targetTimeoutStep.name());

        // Succeed all steps strictly before targetTimeoutStep
        for (Q2rSagaStep step : Q2rSagaStep.values()) {
            if (step == targetTimeoutStep) {
                break;
            }
            SagaCommand cmd = commandPort.latestCommand(saga.id());
            commandPort.applyForwardEffect(cmd);
            saga = engine.handleReply(SagaStepReply.succeeded(
                    saga.id(), "tenant-a", step, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "ok-" + step.name()));
        }

        assertThat(saga.currentStep()).isEqualTo(targetTimeoutStep);
        // Advance clock past step deadline and sweep
        clock.advance(properties.deadlineFor(targetTimeoutStep).plusSeconds(1));
        List<SagaInstance> swept = sweeper.sweepDueDeadlines();
        assertThat(swept).hasSize(1);
        SagaInstance afterTimeout = swept.get(0);

        if (targetTimeoutStep.stepClass() == StepClass.COMPENSATABLE) {
            assertThat(afterTimeout.state()).isEqualTo(SagaState.COMPENSATING);
            // Drive compensations to completion; verify reverse order & idempotent no-op for timed-out step
            SagaInstance current = afterTimeout;
            while (current.state() == SagaState.COMPENSATING) {
                SagaCommand compCmd = commandPort.latestCommand(saga.id());
                assertThat(compCmd.direction()).isEqualTo(SagaStepDirection.COMPENSATION);
                commandPort.applyCompensationEffect(compCmd);
                current = engine.handleReply(SagaStepReply.succeeded(
                        saga.id(), "tenant-a", compCmd.step(), SagaStepDirection.COMPENSATION,
                        compCmd.attempt(), compCmd.commandId(), "comp-ok-" + compCmd.step().name()));
            }
            assertThat(current.state()).isEqualTo(SagaState.COMPENSATED);

            // Timed-out step never applied forward effect -> idempotent no-op compensation succeeded cleanly
            assertThat(commandPort.noOpCompensationCount("tenant-a", event.getQuoteId(), targetTimeoutStep)).isEqualTo(1);
            // Zero active orphaned effects remain for any compensatable step
            assertThat(commandPort.hasActiveEffect("tenant-a", event.getQuoteId(), Q2rSagaStep.CREATE_CONTRACT)).isFalse();
            assertThat(commandPort.hasActiveEffect("tenant-a", event.getQuoteId(), Q2rSagaStep.SUBMIT_ORDER)).isFalse();

            if (targetTimeoutStep == Q2rSagaStep.SUBMIT_ORDER) {
                assertThat(commandPort.compensationCommandsForSaga(saga.id()))
                        .extracting(command -> command.commandName())
                        .containsExactly("CANCEL_ORDER", "VOID_CONTRACT");
            } else {
                assertThat(commandPort.compensationCommandsForSaga(saga.id()))
                        .extracting(command -> command.commandName())
                        .containsExactly("VOID_CONTRACT");
            }
        } else {
            // PIVOT or RETRIABLE -> parked in NEEDS_ATTENTION with ZERO automatic rollback (ADR-027 D-01/D-04)
            assertThat(afterTimeout.state()).isEqualTo(SagaState.NEEDS_ATTENTION);
            assertThat(afterTimeout.deadlineAt()).isNull();
            assertThat(commandPort.compensationCommandsForSaga(saga.id())).isEmpty();
        }
    }

    @Test
    @DisplayName("ADR-027 D-05: failed compensation parks saga in NEEDS_ATTENTION (never dropped)")
    void failedCompensationParksInNeedsAttention() {
        properties.setMaxRetries(0);
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-comp-fail", "tenant-a", true);
        SagaInstance saga = engine.startFromQuoteAccepted(event, "evt-cf", "evt-cf");

        // Fail CREATE_CONTRACT non-retryably -> enters COMPENSATING (VOID_CONTRACT)
        SagaCommand fwd = commandPort.latestCommand(saga.id());
        SagaInstance compensating = engine.handleReply(SagaStepReply.rejected(
                saga.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, fwd.commandId(), false, "Contract service rejected", "rej-fwd"));
        assertThat(compensating.state()).isEqualTo(SagaState.COMPENSATING);

        // Compensation fails non-retryably -> parks in NEEDS_ATTENTION
        SagaCommand comp = commandPort.latestCommand(saga.id());
        SagaInstance parked = engine.handleReply(SagaStepReply.rejected(
                saga.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.COMPENSATION,
                1, comp.commandId(), false, "Void failed downstream", "rej-comp"));
        assertThat(parked.state()).isEqualTo(SagaState.NEEDS_ATTENTION);
        assertThat(parked.deadlineAt()).isNull();
        assertThat(parked.lastError()).contains("Void failed downstream");
    }

    @Test
    @DisplayName("ADR-027 D-06: ON_HOLD pauses without consuming retries or advancing deadlines; release resumes cleanly")
    void holdPausesWithoutConsumingRetriesOrDeadlines() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-hold-1", "tenant-a", true);
        SagaInstance saga = engine.startFromQuoteAccepted(event, "evt-hold-1", "evt-hold-1");
        assertThat(saga.currentAttempt()).isEqualTo(1);
        Instant originalDeadline = saga.deadlineAt();

        // Advance 5 minutes (10 minutes remaining on 15m deadline), then place hold
        clock.advance(Duration.ofMinutes(5));
        SagaInstance held = engine.placeHold(
                saga.id(), "tenant-a", SagaHoldReason.EXPORT_LICENCE, "user:ops-1", "Pending export check");
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.preHoldState()).isEqualTo(SagaState.RUNNING);
        assertThat(held.deadlineAt()).isNull();
        assertThat(held.remainingDeadlineMs()).isEqualTo(Duration.ofMinutes(10).toMillis());
        assertThat(held.currentAttempt()).isEqualTo(1);

        // Advance clock by 4 hours and run sweeper -> held saga is untouched!
        clock.advance(Duration.ofHours(4));
        assertThat(sweeper.sweepDueDeadlines()).isEmpty();
        assertThat(repository.findById(saga.id()).orElseThrow().state()).isEqualTo(SagaState.ON_HOLD);

        // Release hold -> restores RUNNING, attempt still 1, deadline = now + 10m (later than originalDeadline!)
        SagaInstance resumed = engine.releaseHold(saga.id(), "tenant-a", "user:ops-1", "Export cleared");
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.currentAttempt()).isEqualTo(1);
        assertThat(resumed.deadlineAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(resumed.deadlineAt()).isAfter(originalDeadline);
    }

    @Test
    @DisplayName("ADR-025 D-03: optimistic locking detects concurrent version mismatch and prevents lost updates")
    void optimisticLockConflictThrows() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-lock-1", "tenant-a", true);
        SagaInstance saga = engine.startFromQuoteAccepted(event, "evt-lock-1", "evt-lock-1");
        assertThat(saga.version()).isEqualTo(0L);

        // Advance version cleanly to 1
        SagaInstance updated = repository.updateWithOptimisticLock(saga, 0L);
        assertThat(updated.version()).isEqualTo(1L);

        // Stale update with expectedVersion=0 fails with SagaOptimisticLockException
        assertThatThrownBy(() -> repository.updateWithOptimisticLock(saga, 0L))
                .isInstanceOf(SagaOptimisticLockException.class)
                .hasMessageContaining(saga.id().toString());
    }

    @Test
    @DisplayName("tenant isolation: tenant B cannot mutate or query tenant A's saga or step logs")
    void crossTenantAccessIsRejectedAndIsolated() {
        QuoteAcceptedEvent eventA = SagaTestFixtures.quoteAccepted("quote-ta-1", "tenant-a", true);
        SagaInstance sagaA = engine.startFromQuoteAccepted(eventA, "evt-ta-1", "evt-ta-1");
        SagaCommand cmdA = commandPort.latestCommand(sagaA.id());

        assertThat(repository.findByIdAndTenantId(sagaA.id(), "tenant-b")).isEmpty();
        assertThat(repository.findByQuoteIdAndTenantId("quote-ta-1", "tenant-b")).isEmpty();
        assertThat(repository.findStepLogsBySagaIdAndTenantId(sagaA.id(), "tenant-b")).isEmpty();

        assertThatThrownBy(() -> engine.handleReply(SagaStepReply.succeeded(
                sagaA.id(), "tenant-b", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, cmdA.commandId(), "spoof-reply")))
                .isInstanceOf(SagaTenantMismatchException.class);

        assertThatThrownBy(() -> engine.placeHold(
                sagaA.id(), "tenant-b", SagaHoldReason.MANUAL, "user:b", "cross-tenant attempt"))
                .isInstanceOf(SagaTenantMismatchException.class);

        // Tenant A's saga remains untouched and still accepts Tenant A's valid reply
        SagaInstance reloaded = repository.findByIdAndTenantId(sagaA.id(), "tenant-a").orElseThrow();
        assertThat(reloaded.state()).isEqualTo(SagaState.RUNNING);
        assertThat(reloaded.currentStep()).isEqualTo(Q2rSagaStep.CREATE_CONTRACT);
    }

    @Test
    @DisplayName("tenant isolation: cross-tenant QuoteAccepted duplicate and MISSING_SOURCE_DATA repair are rejected without mutating tenant A")
    void crossTenantQuoteAcceptedDuplicateAndRepairAreRejected() {
        // 1. Tenant A saga placed ON_HOLD (MISSING_SOURCE_DATA) due to null lineItems
        QuoteAcceptedEvent missingLinesA = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-hold-tenant-a", "tenant-a");
        SagaInstance heldA = engine.startFromQuoteAccepted(missingLinesA, "evt-hold-a-1", "evt-hold-a-1");
        String originalPayloadA = heldA.payloadJson();
        assertThat(heldA.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(heldA.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(commandPort.commandsForSaga(heldA.id())).isEmpty();

        // Cross-tenant re-emit carrying lineItems MUST be rejected and leave tenant-a ON_HOLD with original payloadJson
        QuoteAcceptedEvent spoofedRepairB = SagaTestFixtures.quoteAccepted("quote-hold-tenant-a", "tenant-b", false);
        assertThatThrownBy(() -> engine.startFromQuoteAccepted(spoofedRepairB, "evt-spoof-repair-b", "evt-spoof-repair-b"))
                .isInstanceOf(SagaTenantMismatchException.class);

        SagaInstance afterSpoofRepair = repository.findByIdAndTenantId(heldA.id(), "tenant-a").orElseThrow();
        assertThat(afterSpoofRepair.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(afterSpoofRepair.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(afterSpoofRepair.payloadJson()).isEqualTo(originalPayloadA);
        assertThat(commandPort.commandsForSaga(heldA.id())).isEmpty();

        // Same-tenant repair (tenant-a) releases MISSING_SOURCE_DATA hold and dispatches step 1 cleanly
        QuoteAcceptedEvent validRepairA = SagaTestFixtures.quoteAccepted("quote-hold-tenant-a", "tenant-a", false);
        SagaInstance resumedA = engine.startFromQuoteAccepted(validRepairA, "evt-repair-a-2", "evt-repair-a-2");
        assertThat(resumedA.id()).isEqualTo(heldA.id());
        assertThat(resumedA.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumedA.holdReason()).isNull();
        assertThat(resumedA.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(heldA.id())).hasSize(1);

        // 2. Cross-tenant duplicate QuoteAccepted for an active tenant-a saga (different eventId & same eventId)
        QuoteAcceptedEvent dupFromB = SagaTestFixtures.quoteAccepted("quote-hold-tenant-a", "tenant-b", true);
        assertThatThrownBy(() -> engine.startFromQuoteAccepted(dupFromB, "evt-dup-b-new", "evt-dup-b-new"))
                .isInstanceOf(SagaTenantMismatchException.class);
        assertThatThrownBy(() -> engine.startFromQuoteAccepted(dupFromB, "evt-repair-a-2", "evt-repair-a-2"))
                .isInstanceOf(SagaTenantMismatchException.class);

        SagaInstance activeA = repository.findByIdAndTenantId(heldA.id(), "tenant-a").orElseThrow();
        assertThat(activeA.state()).isEqualTo(SagaState.RUNNING);
        assertThat(activeA.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(heldA.id())).hasSize(1);
    }

    @Test
    @DisplayName("tenant isolation: concurrent insertIfAbsent conflict reload enforces tenant match")
    void concurrentInsertConflictReloadEnforcesTenantMatch() {
        // Simulate a race where findByTypeAndCorrelationId initially returns empty, then insertIfAbsent conflicts
        // with an already-persisted tenant-a row and reloads it via reloadExistingOrFail.
        java.util.concurrent.atomic.AtomicBoolean hideFirstLookup = new java.util.concurrent.atomic.AtomicBoolean(false);
        InMemorySagaRepository racingRepo = new InMemorySagaRepository() {
            @Override
            public synchronized java.util.Optional<SagaInstance> findByTypeAndCorrelationId(String sagaType, String correlationId) {
                if (hideFirstLookup.compareAndSet(true, false)) {
                    return java.util.Optional.empty();
                }
                return super.findByTypeAndCorrelationId(sagaType, correlationId);
            }
        };
        QuoteToRevenueSagaEngine racingEngine = new QuoteToRevenueSagaEngine(
                racingRepo, inboxClaimer, commandPort, new DefaultContractRequirementPolicy(),
                properties, objectMapper, clock);

        QuoteAcceptedEvent eventA = SagaTestFixtures.quoteAccepted("quote-race-a", "tenant-a", false);
        SagaInstance createdA = racingEngine.startFromQuoteAccepted(eventA, "evt-race-a-1", "evt-race-a-1");

        // Cross-tenant race -> insertIfAbsent returns false -> reloadExistingOrFail MUST throw SagaTenantMismatchException
        hideFirstLookup.set(true);
        QuoteAcceptedEvent raceB = SagaTestFixtures.quoteAccepted("quote-race-a", "tenant-b", false);
        assertThatThrownBy(() -> racingEngine.startFromQuoteAccepted(raceB, "evt-race-b-2", "evt-race-b-2"))
                .isInstanceOf(SagaTenantMismatchException.class);
        assertThat(commandPort.commandsForSaga(createdA.id())).hasSize(1);

        // Same-tenant race -> insertIfAbsent returns false -> reloadExistingOrFail returns existing idempotently
        hideFirstLookup.set(true);
        SagaInstance sameTenantReloaded = racingEngine.startFromQuoteAccepted(eventA, "evt-race-a-3", "evt-race-a-3");
        assertThat(sameTenantReloaded.id()).isEqualTo(createdA.id());
        assertThat(commandPort.commandsForSaga(createdA.id())).hasSize(1);
    }

    @Test
    @DisplayName("QuoteAcceptedSagaListener parses valid QuoteAccepted records and rejects malformed payloads as non-retryable")
    void kafkaListenerParsesValidAndRejectsMalformedPayloads() throws Exception {
        QuoteAcceptedSagaListener listener = new QuoteAcceptedSagaListener(objectMapper, engine);
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-kafka-1", "tenant-a", false);
        String json = objectMapper.writeValueAsString(event);

        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.QUOTE_STATUS_ACCEPTED, 0, 42L, "quote-kafka-1", json);
        record.headers().add(EventHeaders.EVENT_ID, "outbox-uuid-42".getBytes(StandardCharsets.UTF_8));

        listener.onQuoteAccepted(record);
        // Redelivering the exact same Kafka record is a clean no-op
        listener.onQuoteAccepted(record);

        SagaInstance persisted = repository.findByQuoteIdAndTenantId("quote-kafka-1", "tenant-a").orElseThrow();
        assertThat(persisted.state()).isEqualTo(SagaState.RUNNING);
        assertThat(commandPort.commandsForSaga(persisted.id())).hasSize(1);

        ConsumerRecord<String, String> badJson = new ConsumerRecord<>(
                KafkaTopics.QUOTE_STATUS_ACCEPTED, 0, 43L, "bad", "{not-valid-json");
        assertThatThrownBy(() -> listener.onQuoteAccepted(badJson))
                .isInstanceOf(NonRetryableEventException.class);

        ConsumerRecord<String, String> missingQuoteId = new ConsumerRecord<>(
                KafkaTopics.QUOTE_STATUS_ACCEPTED, 0, 44L, "missing", "{\"tenantId\":\"tenant-a\"}");
        assertThatThrownBy(() -> listener.onQuoteAccepted(missingQuoteId))
                .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    @DisplayName("DRG-1018 Defect #3: durable retry_ready_at backoff defers forward and compensation retries until backoff elapses")
    void durableRetryBackoffDefersForwardAndCompensationDispatch() {
        properties.setMaxRetries(2); // 10s then 20s exponential backoff
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-backoff-1", "tenant-a", true);
        SagaInstance started = engine.startFromQuoteAccepted(event, "evt-bo-1", "evt-bo-1");

        // Attempt 1 retryable rejection -> schedules attempt 2 at +10s without synchronous dispatch
        SagaCommand cmd1 = commandPort.latestCommand(started.id());
        SagaInstance afterRej1 = engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, cmd1.commandId(), true, "Transient 503", "rej-1"));
        assertThat(afterRej1.currentAttempt()).isEqualTo(2);
        assertThat(afterRej1.deadlineAt()).isNull();
        assertThat(afterRej1.retryReadyAt()).isEqualTo(START_TIME.plusSeconds(10));
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(1);

        // Before +10s: sweeper does not dispatch
        clock.advance(Duration.ofSeconds(9));
        assertThat(sweeper.sweepDueDeadlines()).isEmpty();
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(1);

        // At +10s: sweeper dispatches attempt 2
        clock.advance(Duration.ofSeconds(1));
        assertThat(sweeper.sweepDueDeadlines()).hasSize(1);
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(2);
        SagaCommand cmd2 = commandPort.latestCommand(started.id());
        assertThat(cmd2.attempt()).isEqualTo(2);

        // Attempt 2 retryable rejection -> schedules attempt 3 at +20s (2.0x multiplier) without synchronous dispatch
        Instant t2 = clock.instant();
        SagaInstance afterRej2 = engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                2, cmd2.commandId(), true, "Still busy", "rej-2"));
        assertThat(afterRej2.currentAttempt()).isEqualTo(3);
        assertThat(afterRej2.deadlineAt()).isNull();
        assertThat(afterRej2.retryReadyAt()).isEqualTo(t2.plusSeconds(20));
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(2);

        clock.advance(Duration.ofSeconds(19));
        assertThat(sweeper.sweepDueRetries()).isEmpty();
        clock.advance(Duration.ofSeconds(1));
        assertThat(sweeper.sweepDueRetries()).hasSize(1);
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(3);

        // Exhaust attempt 3 -> enters COMPENSATING (VOID_CONTRACT attempt 1), then retryable rejection defers comp attempt 2
        SagaCommand cmd3 = commandPort.latestCommand(started.id());
        SagaInstance compStarted = engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                3, cmd3.commandId(), true, "Exhausted", "rej-3"));
        assertThat(compStarted.state()).isEqualTo(SagaState.COMPENSATING);
        SagaCommand comp1 = commandPort.latestCommand(started.id());
        assertThat(comp1.direction()).isEqualTo(SagaStepDirection.COMPENSATION);

        Instant tComp = clock.instant();
        SagaInstance compRetry = engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.COMPENSATION,
                1, comp1.commandId(), true, "Compensator 503", "comp-rej-1"));
        assertThat(compRetry.compensationAttempt()).isEqualTo(2);
        assertThat(compRetry.deadlineAt()).isNull();
        assertThat(compRetry.retryReadyAt()).isEqualTo(tComp.plusSeconds(10));
        assertThat(commandPort.compensationCommandsForSaga(started.id())).hasSize(1);

        clock.advance(Duration.ofSeconds(10));
        assertThat(sweeper.sweepDueRetries()).hasSize(1);
        assertThat(commandPort.compensationCommandsForSaga(started.id())).hasSize(2);
    }

    @Test
    @DisplayName("DRG-1018 Defect #4: manual releaseHold is rejected while MISSING_SOURCE_DATA lacks lineItems")
    void manualReleaseHoldRejectedWhileMissingSourceDataLacksLineItems() {
        QuoteAcceptedEvent missingLines = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-no-release-1", "tenant-a");
        SagaInstance held = engine.startFromQuoteAccepted(missingLines, "evt-nr-1", "evt-nr-1");
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);

        assertThatThrownBy(() -> engine.releaseHold(held.id(), "tenant-a", "user:ops-1", "Premature manual release"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MISSING_SOURCE_DATA");

        // Saga stays ON_HOLD with zero commands dispatched
        SagaInstance stillHeld = repository.findById(held.id()).orElseThrow();
        assertThat(stillHeld.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(stillHeld.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(commandPort.commandsForSaga(held.id())).isEmpty();

        // Empty list also cannot repair MISSING_SOURCE_DATA
        QuoteAcceptedEvent emptyLines = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-no-release-1", "tenant-a");
        emptyLines.setLineItems(List.of());
        SagaInstance stillHeldAfterEmpty = engine.startFromQuoteAccepted(emptyLines, "evt-nr-2", "evt-nr-2");
        assertThat(stillHeldAfterEmpty.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(commandPort.commandsForSaga(held.id())).isEmpty();

        // Only a repaired event with non-empty lineItems resumes execution
        QuoteAcceptedEvent repaired = SagaTestFixtures.quoteAccepted("quote-no-release-1", "tenant-a", false);
        SagaInstance resumed = engine.startFromQuoteAccepted(repaired, "evt-nr-3", "evt-nr-3");
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.holdReason()).isNull();
        assertThat(commandPort.commandsForSaga(held.id())).hasSize(1);
    }

    @Test
    @DisplayName("DRG-1018 Defect #5: replies arriving while ON_HOLD are durably buffered and applied on releaseHold")
    void repliesArrivingWhileOnHoldAreBufferedAndAppliedOnReleaseHold() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-hold-reply-1", "tenant-a", true);
        SagaInstance started = engine.startFromQuoteAccepted(event, "evt-hr-1", "evt-hr-1");
        SagaCommand contractCmd = commandPort.latestCommand(started.id());

        // Place operator hold while CREATE_CONTRACT attempt 1 is in flight
        engine.placeHold(started.id(), "tenant-a", SagaHoldReason.MANUAL, "user:ops-1", "Audit pause");

        // Participant completes CREATE_CONTRACT while saga is ON_HOLD
        SagaStepReply completedWhileHeld = SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, contractCmd.commandId(), "reply-during-hold");
        SagaInstance whileHeld = engine.handleReply(completedWhileHeld);
        assertThat(whileHeld.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(repository.findHeldReplies(started.id())).hasSize(1);
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(1); // SUBMIT_ORDER not dispatched yet

        // Duplicate delivery of the same held reply is idempotent
        engine.handleReply(completedWhileHeld);
        assertThat(repository.findHeldReplies(started.id())).hasSize(1);

        // Releasing hold drains and applies the buffered reply -> immediately advances to SUBMIT_ORDER!
        SagaInstance resumed = engine.releaseHold(started.id(), "tenant-a", "user:ops-1", "Audit cleared");
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(resumed.completedSteps()).containsExactly(Q2rSagaStep.CREATE_CONTRACT);
        assertThat(repository.findHeldReplies(started.id())).isEmpty();
        assertThat(commandPort.forwardCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CREATE_CONTRACT", "SUBMIT_ORDER");
    }

    @ParameterizedTest
    @MethodSource("com.opencrm.order.saga.HeldReplyRace#scenarios")
    void heldReplyAndReleaseSerialize(Q2rSagaStep step, SagaStepDirection direction,
                                      HeldReplyRace.Release release, HeldReplyRace.First first) throws Exception {
        var threads = ManagementFactory.getThreadMXBean();
        var race = new HeldReplyRace(repository, inboxClaimer, commandPort, properties, objectMapper, clock,
                Runnable::run, () -> Thread.currentThread().threadId(),
                (owner, waiter) -> {
                    var info = threads.getThreadInfo(waiter);
                    return info != null && info.getLockOwnerId() == owner;
                },
                key -> claimedKeys.contains(properties.getReplyInboxNamespace() + "::" + key) ? 1 : 0);
        race.verify(step, direction, release, first, null);
    }
}

/** Same interleaving and persisted-state checks for the in-memory monitor and PostgreSQL row lock. */
record HeldReplyRace(SagaRepository repository, SagaInboxClaimer inbox, FaultInjectingSagaCommandPort commands,
                     SagaProperties properties, ObjectMapper mapper, Clock clock, Consumer<Runnable> transaction,
                     LongSupplier sessionId, BiPredicate<Long, Long> blocks, ToIntFunction<String> claims) {

    enum First { REPLY, RELEASE }
    enum Release { DIRECT, MANUAL, LICENCE }

    static Stream<Arguments> scenarios() {
        return cases(Release.DIRECT, Release.MANUAL);
    }

    static Stream<Arguments> postgresScenarios() {
        return cases(Release.DIRECT, Release.MANUAL, Release.LICENCE);
    }

    private static Stream<Arguments> cases(Release... paths) {
        var cases = new ArrayList<Arguments>();
        for (var step : List.of(Q2rSagaStep.CREATE_CONTRACT, Q2rSagaStep.SUBMIT_ORDER)) {
            for (var direction : List.of(SagaStepDirection.FORWARD, SagaStepDirection.COMPENSATION)) {
                for (var path : paths) {
                    for (var first : First.values()) {
                        cases.add(Arguments.of(step, direction, path, first));
                    }
                }
            }
        }
        return cases.stream();
    }

    private QuoteToRevenueSagaEngine engine(Clock time) {
        return new QuoteToRevenueSagaEngine(repository, inbox, commands, new DefaultContractRequirementPolicy(),
                properties, mapper, time);
    }

    private SagaStepReply success(UUID id) {
        var cmd = commands.latestCommand(id);
        return SagaStepReply.succeeded(id, "tenant-a", cmd.step(), cmd.direction(), cmd.attempt(), cmd.commandId(), "ok");
    }

    void verify(Q2rSagaStep step, SagaStepDirection direction, Release release, First first,
                LicenceDeterminationRepository licences) throws Exception {
        var engine = engine(clock);
        boolean reverse = direction == SagaStepDirection.COMPENSATION;
        transaction.accept(() -> engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("race", "tenant-a", true), "start", "start"));
        UUID id = repository.findByQuoteIdAndTenantId("race", "tenant-a").orElseThrow().id();
        UUID orderId = UUID.randomUUID();
        transaction.accept(() -> {
            if (reverse || step == Q2rSagaStep.SUBMIT_ORDER) {
                engine.handleReply(success(id));
            }
            if (reverse) {
                engine.manualCompensate(id, "tenant-a", "ops", "cancel");
                if (step == Q2rSagaStep.CREATE_CONTRACT) {
                    engine.handleReply(success(id));
                }
            }
            var stale = success(id);
            var retried = engine.manualResume(id, "tenant-a", "ops", "retry");
            assertThat(engine.handleReply(stale)).isEqualTo(retried);
            if (release == Release.LICENCE) {
                licences.upsertDetermination(new OrderLicenceDetermination(UUID.randomUUID(), "tenant-a", orderId,
                        id, "US", null, null, LicenceDeterminationStatus.LICENCE_REQUIRED, "rule", "type",
                        "authority", "review", null, null, clock.instant(), null));
            }
            engine.placeHold(id, "tenant-a", release == Release.LICENCE ? SagaHoldReason.EXPORT_LICENCE
                    : SagaHoldReason.MANUAL, "ops", "review");
        });

        var held = repository.findById(id).orElseThrow();
        var reply = success(id);
        assertThat(reply.step()).isEqualTo(step);
        assertThat(reply.direction()).isEqualTo(direction);
        String key = QuoteToRevenueSagaEngine.replyInboxKey(id, direction, step, reply.attempt());
        // Catch inside the transaction so rollback cannot hide an unauthorized write.
        transaction.accept(() -> {
            assertThatThrownBy(() -> engine.handleReply(SagaStepReply.succeeded(id, "tenant-b", step,
                    direction, reply.attempt(), reply.commandId(), "foreign"))).isInstanceOf(SagaTenantMismatchException.class);
            assertThatThrownBy(() -> engine.manualResume(id, "tenant-b", "ops", "foreign"))
                    .isInstanceOf(SagaTenantMismatchException.class);
        });
        assertThat(repository.findById(id)).contains(held);
        assertThat(repository.findHeldReplies(id)).isEmpty();
        assertThat(claims.applyAsInt(key)).isZero();
        int before = commands.commandsForSaga(id).size();

        var replyGate = new ReadGate();
        var releaseGate = new ReadGate();
        var participant = engine(replyGate);
        var operator = engine(releaseGate);
        Runnable resume = switch (release) {
            case DIRECT -> () -> operator.releaseHold(id, "tenant-a", "ops", "approved");
            case MANUAL -> () -> operator.manualResume(id, "tenant-a", "ops", "approved");
            case LICENCE -> () -> new LicenseDeterminationService(licences, operator, null, null, clock)
                    .recordLicenceClearance("tenant-a", orderId, "ref", "ops");
        };
        boolean contended = overlap(first, replyGate, () -> participant.handleReply(reply), releaseGate, resume);

        var saved = repository.findById(id).orElseThrow();
        assertThat(repository.findHeldReplies(id)).as("%s %s %s %s, state=%s, version=%s, contended=%s",
                step, direction, release, first, saved.state(), saved.version(), contended).isEmpty();
        assertThat(contended).as("second session waited for first at the saga read").isTrue();
        assertThat(saved.version()).isEqualTo(held.version() + 2);
        assertThat(claims.applyAsInt(key)).isOne();
        var logs = repository.findStepLogsBySagaId(id);
        assertThat(logs).filteredOn(log -> log.outcome() == SagaStepOutcome.HOLD_RELEASED).hasSize(1);
        assertThat(logs).filteredOn(log -> log.step() == step && log.direction() == direction
                && log.outcome() == (reverse ? SagaStepOutcome.COMPENSATED : SagaStepOutcome.SUCCEEDED)).hasSize(1);

        boolean terminal = reverse && step == Q2rSagaStep.CREATE_CONTRACT;
        if (terminal) {
            assertThat(saved.state()).isEqualTo(SagaState.COMPENSATED);
            assertThat(saved.compensatedSteps()).containsExactly(Q2rSagaStep.SUBMIT_ORDER, Q2rSagaStep.CREATE_CONTRACT);
            assertThat(saved.compensationStep()).isNull();
        } else {
            var next = reverse ? Q2rSagaStep.CREATE_CONTRACT
                    : step == Q2rSagaStep.CREATE_CONTRACT ? Q2rSagaStep.SUBMIT_ORDER : Q2rSagaStep.CREATE_BILLING_SCHEDULE;
            assertThat(saved.state()).isEqualTo(reverse ? SagaState.COMPENSATING : SagaState.RUNNING);
            assertThat(reverse ? saved.compensationStep() : saved.currentStep()).isEqualTo(next);
            assertThat(reverse ? saved.compensatedSteps() : saved.completedSteps()).endsWith(step);
            assertThat(commands.latestCommand(id).step()).isEqualTo(next);
            assertThat(commands.latestCommand(id).direction()).isEqualTo(direction);
            assertThat(commands.latestCommand(id).attempt()).isOne();
        }
        transaction.accept(() -> engine.handleReply(reply));
        assertThat(repository.findById(id)).contains(saved);
        assertThat(repository.findStepLogsBySagaId(id)).containsExactlyInAnyOrderElementsOf(logs);
        assertThat(repository.findHeldReplies(id)).isEmpty();
        assertThat(commands.commandsForSaga(id)).hasSize(before + (terminal ? 0 : 1));
    }

    // Both paths consult the clock after reading the held state and before the first write.
    private final class ReadGate extends Clock {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch proceed = new CountDownLatch(1);
        private volatile long session;

        @Override public ZoneId getZone() { return clock.getZone(); }
        @Override public Clock withZone(ZoneId zone) { return clock.withZone(zone); }

        @Override
        public Instant instant() {
            reached.countDown();
            try {
                assertThat(proceed.await(15, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            return clock.instant();
        }

        void run(Runnable work) {
            transaction.accept(() -> {
                session = sessionId.getAsLong();
                work.run();
            });
        }
    }

    private boolean overlap(First first, ReadGate reply, Runnable deliver, ReadGate release, Runnable resume)
            throws Exception {
        boolean replyFirst = first == First.REPLY;
        var owner = replyFirst ? reply : release;
        var waiter = replyFirst ? release : reply;
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(() -> owner.run(replyFirst ? deliver : resume));
            assertThat(owner.reached.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> b = pool.submit(() -> waiter.run(replyFirst ? resume : deliver));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean contended = false;
            while (waiter.reached.getCount() > 0 && !b.isDone()) {
                if (waiter.session != 0 && blocks.test(owner.session, waiter.session)) {
                    contended = true;
                    break;
                }
                if (System.nanoTime() > until) {
                    throw new AssertionError("No read or observable lock contention");
                }
                Thread.yield();
            }
            // With two stale reads, commit the empty drain first, then allow the stranded insert.
            // With locking, always let the owner commit before waiting for its peer.
            if (contended || !replyFirst) {
                owner.proceed.countDown();
                a.get(5, TimeUnit.SECONDS);
                waiter.proceed.countDown();
                b.get(5, TimeUnit.SECONDS);
            } else {
                release.proceed.countDown();
                b.get(5, TimeUnit.SECONDS);
                reply.proceed.countDown();
                a.get(5, TimeUnit.SECONDS);
            }
            assertThat(waiter.session).isNotEqualTo(owner.session);
            return contended;
        } finally {
            owner.proceed.countDown();
            waiter.proceed.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }
}
