package com.opencrm.order.saga.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.model.Q2rSagaDefinition;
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
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.persistence.SagaTenantMismatchException;
import com.opencrm.order.saga.port.ContractRequirementPolicy;
import com.opencrm.order.saga.port.SagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persisted Quote-to-Revenue (SAGA-01) process manager (ADR-024, ADR-025, ADR-027, DEC-002 OD-02/OD-03).
 *
 * <p>Every state transition, {@code orders.saga_step_log} append, inbox claim, and {@link SagaCommandPort} dispatch
 * executes atomically inside a single database transaction with an active {@link EventCorrelation} scope keyed by
 * {@code quoteId}.
 */
@Slf4j
public class QuoteToRevenueSagaEngine {

    private final SagaRepository repository;
    private final SagaInboxClaimer inboxClaimer;
    private final SagaCommandPort commandPort;
    private final ContractRequirementPolicy contractRequirementPolicy;
    private final SagaProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public QuoteToRevenueSagaEngine(
            SagaRepository repository,
            SagaInboxClaimer inboxClaimer,
            SagaCommandPort commandPort,
            ContractRequirementPolicy contractRequirementPolicy,
            SagaProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        Q2rSagaDefinition.validateStepDefinitions(Q2rSagaDefinition.steps());
        this.repository = repository;
        this.inboxClaimer = inboxClaimer;
        this.commandPort = commandPort;
        this.contractRequirementPolicy = contractRequirementPolicy;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Starts a Quote-to-Revenue saga from {@link QuoteAcceptedEvent}, or returns the existing saga idempotently on
     * duplicate delivery. Enforces one saga per {@code quoteId} via {@code KafkaInbox} claim + DB unique constraint.
     *
     * <p>Per ADR-024 D-04, a payload with {@code lineItems == null} (pre-PR #575 outbox row) is placed {@code ON_HOLD}
     * with {@link SagaHoldReason#MISSING_SOURCE_DATA} and never fulfilled empty. A subsequent re-emitted
     * {@code QuoteAccepted} carrying non-null {@code lineItems} supplies the missing lines and releases the hold.
     */
    @Transactional
    public SagaInstance startFromQuoteAccepted(QuoteAcceptedEvent event, String inboxEventId, String causationId) {
        if (event == null || event.getQuoteId() == null || event.getQuoteId().isBlank()) {
            throw new NonRetryableEventException("QuoteAcceptedEvent must carry a non-blank quoteId");
        }
        String quoteId = event.getQuoteId();
        String tenantId = blankToNull(event.getTenantId());
        String effectiveCausation = blankToNull(causationId) != null ? causationId : blankToNull(inboxEventId);

        if (inboxEventId != null && !inboxEventId.isBlank()) {
            boolean claimed = inboxClaimer.claimKey(properties.getConsumerGroup(), inboxEventId);
            if (!claimed) {
                log.info("Skipping duplicate QuoteAccepted inbox eventId={} quoteId={}", inboxEventId, quoteId);
                SagaInstance existing = repository.findByTypeAndCorrelationId(Q2rSagaDefinition.SAGA_TYPE, quoteId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Inbox event " + inboxEventId + " was already claimed but no saga exists for quoteId=" + quoteId));
                enforceTenantMatch(existing, tenantId);
                return existing;
            }
        }

        Optional<SagaInstance> existingOpt = repository.findByTypeAndCorrelationId(Q2rSagaDefinition.SAGA_TYPE, quoteId);
        if (existingOpt.isPresent()) {
            SagaInstance existing = existingOpt.get();
            enforceTenantMatch(existing, tenantId);
            // ADR-024 D-04 repair: re-emitted QuoteAccepted carrying non-empty lineItems releases MISSING_SOURCE_DATA hold.
            if (existing.state() == SagaState.ON_HOLD
                    && existing.holdReason() == SagaHoldReason.MISSING_SOURCE_DATA
                    && hasNonEmptyLineItems(event)) {
                return supplyMissingLineItemsAndResume(existing, event, effectiveCausation);
            }
            log.info("Quote-to-Revenue saga already exists for quoteId={} sagaId={} state={}; ignoring duplicate",
                    quoteId, existing.id(), existing.state());
            return existing;
        }

        Instant now = clock.instant();
        boolean contractRequired = contractRequirementPolicy.requiresContract(event);
        Q2rSagaStep firstStep = Q2rSagaDefinition.firstApplicableStep(contractRequired);
        List<Q2rSagaStep> skippedSteps = contractRequired ? List.of() : List.of(Q2rSagaStep.CREATE_CONTRACT);
        String payloadJson = serializeEvent(event);
        UUID sagaId = UUID.randomUUID();

        if (!hasNonEmptyLineItems(event)) {
            SagaInstance held = new SagaInstance(
                    sagaId,
                    Q2rSagaDefinition.SAGA_TYPE,
                    quoteId,
                    quoteId,
                    tenantId,
                    SagaState.ON_HOLD,
                    firstStep,
                    0,
                    null,
                    0,
                    List.of(),
                    List.of(),
                    skippedSteps,
                    0L,
                    null,
                    null,
                    SagaHoldReason.MISSING_SOURCE_DATA,
                    SagaState.RUNNING,
                    payloadJson,
                    null,
                    now,
                    now,
                    null
            );
            if (!repository.insertIfAbsent(held)) {
                return reloadExistingOrFail(quoteId, tenantId);
            }
            repository.appendStepLog(lifecycleLog(
                    held, firstStep, SagaStepOutcome.HELD, effectiveCausation,
                    null, "Placed ON_HOLD: QuoteAccepted lacks lineItems (ADR-024 D-04)", now));
            return held;
        }

        Instant deadlineAt = now.plus(properties.deadlineFor(firstStep));
        SagaInstance created = new SagaInstance(
                sagaId,
                Q2rSagaDefinition.SAGA_TYPE,
                quoteId,
                quoteId,
                tenantId,
                SagaState.RUNNING,
                firstStep,
                1,
                null,
                0,
                List.of(),
                List.of(),
                skippedSteps,
                0L,
                deadlineAt,
                null,
                null,
                null,
                payloadJson,
                null,
                now,
                now,
                null
        );
        if (!repository.insertIfAbsent(created)) {
            return reloadExistingOrFail(quoteId, tenantId);
        }

        try (EventCorrelation.Scope _ = EventCorrelation.begin(quoteId, effectiveCausation)) {
            if (!contractRequired) {
                repository.appendStepLog(new SagaStepLogEntry(
                        UUID.randomUUID(),
                        created.id(),
                        created.tenantId(),
                        Q2rSagaStep.CREATE_CONTRACT,
                        Q2rSagaStep.CREATE_CONTRACT.stepClass(),
                        SagaStepDirection.FORWARD,
                        null,
                        null,
                        0,
                        SagaStepOutcome.SKIPPED,
                        quoteId,
                        effectiveCausation,
                        null,
                        null,
                        "Standard-terms quote does not require contract (ADR-024 D-03)",
                        now
                ));
            }
            dispatchCommand(created, firstStep, SagaStepDirection.FORWARD, 1, deadlineAt, effectiveCausation, now);
        }
        return created;
    }

    /**
     * Handles an asynchronous forward or compensation step reply. Claimed once via {@code KafkaInbox.claimKey}
     * on {@code (sagaId, direction, step, attempt)}. Stale replies from earlier attempts are safely ignored.
     */
    @Transactional
    public SagaInstance handleReply(SagaStepReply reply) {
        Objects.requireNonNull(reply, "reply must not be null");
        Objects.requireNonNull(reply.sagaId(), "reply.sagaId must not be null");
        Objects.requireNonNull(reply.step(), "reply.step must not be null");
        Objects.requireNonNull(reply.direction(), "reply.direction must not be null");
        Objects.requireNonNull(reply.status(), "reply.status must not be null");

        return repository.withLockedSaga(reply.sagaId(), saga -> handleReplyLocked(saga, reply));
    }

    private SagaInstance handleReplyLocked(SagaInstance saga, SagaStepReply reply) {
        enforceTenantMatch(saga, reply.tenantId());

        if (saga.state() == SagaState.ON_HOLD) {
            Instant now = clock.instant();
            boolean buffered = repository.bufferHeldReply(reply, now);
            log.info("Buffered reply for held sagaId={} step={} direction={} attempt={} newlyBuffered={} (DRG-1018)",
                    saga.id(), reply.step(), reply.direction(), reply.attempt(), buffered);
            return saga;
        }

        String replyKey = replyInboxKey(reply.sagaId(), reply.direction(), reply.step(), reply.attempt());
        if (!inboxClaimer.claimKey(properties.getReplyInboxNamespace(), replyKey)) {
            log.info("Skipping duplicate reply inbox key={}", replyKey);
            return saga;
        }

        if (reply.direction() == SagaStepDirection.FORWARD) {
            if (saga.state() != SagaState.RUNNING
                    || saga.currentStep() != reply.step()
                    || saga.currentAttempt() != reply.attempt()) {
                log.info("Ignoring stale forward reply sagaId={} replyStep={} replyAttempt={} currentState={} currentStep={} currentAttempt={}",
                        saga.id(), reply.step(), reply.attempt(), saga.state(), saga.currentStep(), saga.currentAttempt());
                return saga;
            }
            return handleForwardReply(saga, reply);
        }

        if (reply.direction() == SagaStepDirection.COMPENSATION) {
            if (saga.state() != SagaState.COMPENSATING
                    || saga.compensationStep() != reply.step()
                    || saga.compensationAttempt() != reply.attempt()) {
                log.info("Ignoring stale compensation reply sagaId={} replyStep={} replyAttempt={} currentState={} compStep={} compAttempt={}",
                        saga.id(), reply.step(), reply.attempt(), saga.state(), saga.compensationStep(), saga.compensationAttempt());
                return saga;
            }
            return handleCompensationReply(saga, reply);
        }

        return saga;
    }

    /**
     * Places an active saga {@code ON_HOLD} without consuming retries or advancing deadlines (ADR-027 D-06).
     */
    @Transactional
    public SagaInstance placeHold(UUID sagaId, String tenantId, SagaHoldReason holdReason, String actor, String details) {
        Objects.requireNonNull(holdReason, "holdReason must not be null");
        return repository.withLockedSaga(sagaId, saga -> placeHoldLocked(saga, tenantId, holdReason, actor, details));
    }

    private SagaInstance placeHoldLocked(
            SagaInstance saga, String tenantId, SagaHoldReason holdReason, String actor, String details) {
        UUID sagaId = saga.id();
        enforceTenantMatch(saga, tenantId);

        if (saga.state() == SagaState.ON_HOLD && saga.holdReason() == holdReason) {
            return saga;
        }
        if (!saga.state().isActive()) {
            throw new IllegalStateException("Cannot place hold on saga " + sagaId + " in state " + saga.state());
        }

        Instant now = clock.instant();
        Instant preservedRetryReadyAt = saga.retryReadyAt();
        Long remainingMs;
        if (preservedRetryReadyAt != null) {
            remainingMs = Math.max(0L, Duration.between(now, preservedRetryReadyAt).toMillis());
        } else if (saga.deadlineAt() != null) {
            remainingMs = Math.max(0L, Duration.between(now, saga.deadlineAt()).toMillis());
        } else {
            remainingMs = null;
        }
        SagaInstance held = new SagaInstance(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                SagaState.ON_HOLD,
                saga.currentStep(),
                saga.currentAttempt(),
                saga.compensationStep(),
                saga.compensationAttempt(),
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.version(),
                null,
                remainingMs,
                holdReason,
                saga.state(),
                saga.payloadJson(),
                saga.lastError(),
                saga.createdAt(),
                now,
                saga.completedAt(),
                preservedRetryReadyAt
        );
        SagaInstance saved = repository.updateWithOptimisticLock(held, saga.version());
        Q2rSagaStep activeStep = saga.state() == SagaState.COMPENSATING ? saga.compensationStep() : saga.currentStep();
        String fullReason = details != null && !details.isBlank()
                ? holdReason.name() + ": " + details
                : holdReason.name();
        repository.appendStepLog(lifecycleLog(saved, activeStep, SagaStepOutcome.HELD, null, actor, fullReason, now));
        return saved;
    }

    /**
     * Releases an {@code ON_HOLD} saga back to its {@code preHoldState}, restoring its remaining deadline without
     * consuming retries (ADR-027 D-06).
     */
    @Transactional
    public SagaInstance releaseHold(UUID sagaId, String tenantId, String actor, String reason) {
        return repository.withLockedSaga(sagaId, saga -> releaseHoldLocked(saga, tenantId, actor, reason));
    }

    private SagaInstance releaseHoldLocked(
            SagaInstance saga, String tenantId, String actor, String reason) {
        UUID sagaId = saga.id();
        enforceTenantMatch(saga, tenantId);

        if (saga.state() != SagaState.ON_HOLD) {
            throw new IllegalStateException("Saga " + sagaId + " is not ON_HOLD (current state: " + saga.state() + ")");
        }
        if (saga.holdReason() == SagaHoldReason.MISSING_SOURCE_DATA && !payloadHasLineItems(saga.payloadJson())) {
            throw new IllegalStateException(
                    "Cannot manually release MISSING_SOURCE_DATA hold for saga " + sagaId
                            + " until a repaired QuoteAccepted event supplies non-empty lineItems");
        }
        SagaState targetState = saga.preHoldState() != null ? saga.preHoldState() : SagaState.RUNNING;
        Q2rSagaStep activeStep = targetState == SagaState.COMPENSATING ? saga.compensationStep() : saga.currentStep();
        Instant now = clock.instant();

        boolean needsInitialDispatch = targetState == SagaState.RUNNING && saga.currentAttempt() == 0;
        int nextAttempt = needsInitialDispatch ? 1 : saga.currentAttempt();
        boolean waitingForRetry = saga.retryReadyAt() != null;
        Instant restoredDeadline;
        Instant restoredRetryReadyAt;
        if (waitingForRetry) {
            restoredDeadline = null;
            restoredRetryReadyAt = saga.remainingDeadlineMs() != null
                    ? now.plusMillis(saga.remainingDeadlineMs())
                    : now;
        } else {
            restoredDeadline = saga.remainingDeadlineMs() != null
                    ? now.plusMillis(saga.remainingDeadlineMs())
                    : now.plus(properties.deadlineFor(activeStep));
            restoredRetryReadyAt = null;
        }

        SagaInstance resumed = new SagaInstance(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                targetState,
                saga.currentStep(),
                nextAttempt,
                saga.compensationStep(),
                saga.compensationAttempt(),
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.version(),
                restoredDeadline,
                null,
                null,
                null,
                saga.payloadJson(),
                saga.lastError(),
                saga.createdAt(),
                now,
                saga.completedAt(),
                restoredRetryReadyAt
        );
        SagaInstance saved = repository.updateWithOptimisticLock(resumed, saga.version());
        repository.appendStepLog(lifecycleLog(
                saved, activeStep, SagaStepOutcome.HOLD_RELEASED, null, actor,
                blankToNull(reason) != null ? reason : "Hold released", now));
        if (needsInitialDispatch) {
            try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), "hold-release:" + saved.id())) {
                dispatchCommand(saved, activeStep, SagaStepDirection.FORWARD, 1, restoredDeadline,
                        "hold-release:" + saved.id(), now);
            }
        }
        List<SagaStepReply> bufferedReplies = repository.drainHeldReplies(saved.id());
        SagaInstance current = saved;
        for (SagaStepReply buffered : bufferedReplies) {
            current = handleReply(buffered);
        }
        return current;
    }

    /**
     * Operator-initiated manual resume for an {@code ON_HOLD}, {@code NEEDS_ATTENTION}, or stalled active saga
     * (DRG-507 / SAGA-03). Releases holds via {@link #releaseHold} or advances and re-dispatches the active step,
     * recording the operator actor and reason in {@code orders.saga_step_log}.
     */
    @Transactional
    public SagaInstance manualResume(UUID sagaId, String tenantId, String actor, String reason) {
        String verifiedActor = requireOperatorActor(actor);
        String verifiedReason = requireReason(reason);
        return repository.withLockedSaga(sagaId, saga -> manualResumeLocked(saga, tenantId, verifiedActor, verifiedReason));
    }

    private SagaInstance manualResumeLocked(
            SagaInstance saga, String tenantId, String verifiedActor, String verifiedReason) {
        UUID sagaId = saga.id();
        enforceTenantMatch(saga, tenantId);

        if (saga.state() == SagaState.ON_HOLD) {
            return releaseHoldLocked(saga, tenantId, verifiedActor, verifiedReason);
        }
        if (saga.state().isTerminal()) {
            throw new IllegalStateException("Cannot manually resume terminal saga " + sagaId + " in state " + saga.state());
        }

        Instant now = clock.instant();
        String causationId = "manual-resume:" + saga.id() + ":" + now.toEpochMilli();
        boolean resumingCompensation = saga.state() == SagaState.COMPENSATING
                || (saga.state() == SagaState.NEEDS_ATTENTION && saga.compensationStep() != null);

        if (resumingCompensation) {
            Q2rSagaStep step = saga.compensationStep();
            if (step == null) {
                throw new IllegalStateException("Saga " + sagaId + " has no compensation step to resume");
            }
            int nextAttempt = saga.compensationAttempt() + 1;
            Instant nextDeadline = now.plus(properties.deadlineFor(step));
            SagaInstance resumed = new SagaInstance(
                    saga.id(),
                    saga.sagaType(),
                    saga.correlationId(),
                    saga.quoteId(),
                    saga.tenantId(),
                    SagaState.COMPENSATING,
                    saga.currentStep(),
                    saga.currentAttempt(),
                    step,
                    nextAttempt,
                    saga.completedSteps(),
                    saga.compensatedSteps(),
                    saga.skippedSteps(),
                    saga.version(),
                    nextDeadline,
                    null,
                    null,
                    null,
                    saga.payloadJson(),
                    null,
                    saga.createdAt(),
                    now,
                    null,
                    null
            );
            SagaInstance saved = repository.updateWithOptimisticLock(resumed, saga.version());
            repository.appendStepLog(lifecycleLog(
                    saved, step, SagaStepOutcome.MANUAL_RESUMED, causationId, verifiedActor, verifiedReason, now));
            try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), causationId)) {
                dispatchCommand(saved, step, SagaStepDirection.COMPENSATION, nextAttempt, nextDeadline, causationId, now);
            }
            return saved;
        }

        Q2rSagaStep step = saga.currentStep();
        if (step == null) {
            throw new IllegalStateException("Saga " + sagaId + " has no active forward step to resume");
        }
        int nextAttempt = saga.currentAttempt() + 1;
        Instant nextDeadline = now.plus(properties.deadlineFor(step));
        SagaInstance resumed = new SagaInstance(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                SagaState.RUNNING,
                step,
                nextAttempt,
                null,
                0,
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.version(),
                nextDeadline,
                null,
                null,
                null,
                saga.payloadJson(),
                null,
                saga.createdAt(),
                now,
                null,
                null
        );
        SagaInstance saved = repository.updateWithOptimisticLock(resumed, saga.version());
        repository.appendStepLog(lifecycleLog(
                saved, step, SagaStepOutcome.MANUAL_RESUMED, causationId, verifiedActor, verifiedReason, now));
        try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), causationId)) {
            dispatchCommand(saved, step, SagaStepDirection.FORWARD, nextAttempt, nextDeadline, causationId, now);
        }
        return saved;
    }

    /**
     * Operator-initiated manual compensation for a pre-pivot non-terminal saga (DRG-507 / SAGA-03, ADR-027 D-01/D-04).
     * Refuses terminal sagas, already-compensating sagas, and sagas that have passed the {@code PIVOT} step
     * ({@code CREATE_BILLING_SCHEDULE}). Appends the operator decision to {@code orders.saga_step_log} and dispatches
     * the reverse compensation plan.
     */
    @Transactional
    public SagaInstance manualCompensate(UUID sagaId, String tenantId, String actor, String reason) {
        String verifiedActor = requireOperatorActor(actor);
        String verifiedReason = requireReason(reason);
        return repository.withLockedSaga(sagaId, saga -> manualCompensateLocked(saga, tenantId, verifiedActor, verifiedReason));
    }

    private SagaInstance manualCompensateLocked(
            SagaInstance saga, String tenantId, String verifiedActor, String verifiedReason) {
        UUID sagaId = saga.id();
        enforceTenantMatch(saga, tenantId);

        if (saga.state().isTerminal()) {
            throw new IllegalStateException("Cannot manually compensate terminal saga " + sagaId + " in state " + saga.state());
        }
        if (saga.state() == SagaState.COMPENSATING) {
            throw new IllegalStateException("Saga " + sagaId + " is already COMPENSATING");
        }
        if (saga.completedSteps().contains(Q2rSagaStep.CREATE_BILLING_SCHEDULE)) {
            throw new IllegalStateException(
                    "Cannot manually compensate saga " + sagaId + " after PIVOT step CREATE_BILLING_SCHEDULE has completed");
        }

        Instant now = clock.instant();
        String causationId = "manual-compensate:" + saga.id() + ":" + now.toEpochMilli();
        Q2rSagaStep stepForPlan = saga.currentStep() != null && saga.currentAttempt() > 0 ? saga.currentStep() : null;
        List<Q2rSagaStep> plan = Q2rSagaDefinition.compensationPlan(
                stepForPlan, saga.completedSteps(), saga.compensatedSteps());

        if (plan.isEmpty()) {
            SagaInstance compensated = new SagaInstance(
                    saga.id(),
                    saga.sagaType(),
                    saga.correlationId(),
                    saga.quoteId(),
                    saga.tenantId(),
                    SagaState.COMPENSATED,
                    saga.currentStep(),
                    saga.currentAttempt(),
                    null,
                    0,
                    saga.completedSteps(),
                    saga.compensatedSteps(),
                    saga.skippedSteps(),
                    saga.version(),
                    null,
                    null,
                    null,
                    null,
                    saga.payloadJson(),
                    saga.lastError(),
                    saga.createdAt(),
                    now,
                    now,
                    null
            );
            SagaInstance saved = repository.updateWithOptimisticLock(compensated, saga.version());
            repository.appendStepLog(lifecycleLog(
                    saved, saga.currentStep(), SagaStepOutcome.MANUAL_COMPENSATION_TRIGGERED,
                    causationId, verifiedActor, verifiedReason, now));
            return saved;
        }

        Q2rSagaStep firstCompStep = plan.get(0);
        Instant compDeadline = now.plus(properties.deadlineFor(firstCompStep));
        SagaInstance compensating = new SagaInstance(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                SagaState.COMPENSATING,
                saga.currentStep(),
                saga.currentAttempt(),
                firstCompStep,
                1,
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.version(),
                compDeadline,
                null,
                null,
                null,
                saga.payloadJson(),
                saga.lastError(),
                saga.createdAt(),
                now,
                null,
                null
        );
        SagaInstance saved = repository.updateWithOptimisticLock(compensating, saga.version());
        repository.appendStepLog(lifecycleLog(
                saved, firstCompStep, SagaStepOutcome.MANUAL_COMPENSATION_TRIGGERED,
                causationId, verifiedActor, verifiedReason, now));
        repository.appendStepLog(stepEventLog(
                saved, firstCompStep, SagaStepDirection.COMPENSATION, firstCompStep.compensationCommand(), null, 1,
                SagaStepOutcome.COMPENSATION_STARTED, causationId, null,
                "Manual reverse compensation plan: " + plan, now));
        try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), causationId)) {
            dispatchCommand(saved, firstCompStep, SagaStepDirection.COMPENSATION, 1, compDeadline, causationId, now);
        }
        return saved;
    }

    private static String requireOperatorActor(String actor) {
        String trimmed = blankToNull(actor);
        if (trimmed == null || ("sys" + "tem").equalsIgnoreCase(trimmed)) {
            throw new IllegalArgumentException("An authenticated non-automated operator actor is required");
        }
        return trimmed;
    }

    private static String requireReason(String reason) {
        String trimmed = blankToNull(reason);
        if (trimmed == null) {
            throw new IllegalArgumentException("A non-blank reason is required for manual saga intervention");
        }
        return trimmed;
    }

    /**
     * Dispatches a scheduled retry whose {@code retry_ready_at} backoff has expired, leased by
     * {@link SagaDeadlineSweeper} inside its {@code FOR UPDATE SKIP LOCKED} transaction (DRG-1018).
     */
    SagaInstance dispatchDueRetry(SagaInstance leasedSaga) {
        if (leasedSaga.retryReadyAt() == null || !leasedSaga.state().isActive()) {
            return leasedSaga;
        }
        Instant now = clock.instant();
        String causationId = "retry-sweeper:" + leasedSaga.id();
        Q2rSagaStep step;
        SagaStepDirection direction;
        int attempt;
        if (leasedSaga.state() == SagaState.RUNNING) {
            step = leasedSaga.currentStep();
            direction = SagaStepDirection.FORWARD;
            attempt = leasedSaga.currentAttempt();
        } else if (leasedSaga.state() == SagaState.COMPENSATING) {
            step = leasedSaga.compensationStep();
            direction = SagaStepDirection.COMPENSATION;
            attempt = leasedSaga.compensationAttempt();
        } else {
            return leasedSaga;
        }
        Instant nextDeadline = now.plus(properties.deadlineFor(step));
        SagaInstance dispatched = new SagaInstance(
                leasedSaga.id(),
                leasedSaga.sagaType(),
                leasedSaga.correlationId(),
                leasedSaga.quoteId(),
                leasedSaga.tenantId(),
                leasedSaga.state(),
                leasedSaga.currentStep(),
                leasedSaga.currentAttempt(),
                leasedSaga.compensationStep(),
                leasedSaga.compensationAttempt(),
                leasedSaga.completedSteps(),
                leasedSaga.compensatedSteps(),
                leasedSaga.skippedSteps(),
                leasedSaga.version(),
                nextDeadline,
                null,
                null,
                null,
                leasedSaga.payloadJson(),
                leasedSaga.lastError(),
                leasedSaga.createdAt(),
                now,
                null,
                null
        );
        SagaInstance saved = repository.updateWithOptimisticLock(dispatched, leasedSaga.version());
        try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), causationId)) {
            dispatchCommand(saved, step, direction, attempt, nextDeadline, causationId, now);
        }
        return saved;
    }

    /**
     * Handles a due deadline leased by {@link SagaDeadlineSweeper} inside its {@code FOR UPDATE SKIP LOCKED} transaction.
     * Opens an {@link EventCorrelation} scope keyed by {@code quoteId} (ADR-025 D-04).
     */
    SagaInstance handleTimeout(SagaInstance leasedSaga) {
        Instant now = clock.instant();
        String causationId = "sweeper:" + leasedSaga.id();

        try (EventCorrelation.Scope _ = EventCorrelation.begin(leasedSaga.correlationId(), causationId)) {
            if (leasedSaga.state() == SagaState.RUNNING) {
                Q2rSagaStep step = leasedSaga.currentStep();
                int attempt = leasedSaga.currentAttempt();
                String timeoutError = "Step " + step.name() + " timed out on attempt " + attempt;

                if (attempt <= properties.getMaxRetries()) {
                    int nextAttempt = attempt + 1;
                    Duration backoff = properties.backoffForAttempt(nextAttempt);
                    boolean deferDispatch = backoff.compareTo(Duration.ZERO) > 0;
                    Instant retryReadyAt = deferDispatch ? now.plus(backoff) : null;
                    Instant nextDeadline = deferDispatch ? null : now.plus(properties.deadlineFor(step));
                    SagaInstance retried = new SagaInstance(
                            leasedSaga.id(),
                            leasedSaga.sagaType(),
                            leasedSaga.correlationId(),
                            leasedSaga.quoteId(),
                            leasedSaga.tenantId(),
                            SagaState.RUNNING,
                            step,
                            nextAttempt,
                            leasedSaga.compensationStep(),
                            leasedSaga.compensationAttempt(),
                            leasedSaga.completedSteps(),
                            leasedSaga.compensatedSteps(),
                            leasedSaga.skippedSteps(),
                            leasedSaga.version(),
                            nextDeadline,
                            null,
                            null,
                            null,
                            leasedSaga.payloadJson(),
                            timeoutError,
                            leasedSaga.createdAt(),
                            now,
                            null,
                            retryReadyAt
                    );
                    SagaInstance saved = repository.updateWithOptimisticLock(retried, leasedSaga.version());
                    repository.appendStepLog(stepEventLog(
                            saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), null, attempt,
                            SagaStepOutcome.TIMED_OUT, causationId, timeoutError, null, now));
                    repository.appendStepLog(stepEventLog(
                            saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), null, nextAttempt,
                            SagaStepOutcome.RETRY_SCHEDULED, causationId, null, "Backoff " + backoff, now));
                    if (!deferDispatch) {
                        dispatchCommand(saved, step, SagaStepDirection.FORWARD, nextAttempt, nextDeadline, causationId, now);
                    }
                    return saved;
                }

                return transitionExhaustedForwardStep(leasedSaga, timeoutError, causationId, true, now);
            }

            if (leasedSaga.state() == SagaState.COMPENSATING) {
                Q2rSagaStep compStep = leasedSaga.compensationStep();
                int compAttempt = leasedSaga.compensationAttempt();
                String timeoutError = "Compensation " + compStep.compensationCommand()
                        + " for step " + compStep.name() + " timed out on attempt " + compAttempt;

                if (compAttempt <= properties.getMaxRetries()) {
                    int nextAttempt = compAttempt + 1;
                    Duration backoff = properties.backoffForAttempt(nextAttempt);
                    boolean deferDispatch = backoff.compareTo(Duration.ZERO) > 0;
                    Instant retryReadyAt = deferDispatch ? now.plus(backoff) : null;
                    Instant nextDeadline = deferDispatch ? null : now.plus(properties.deadlineFor(compStep));
                    SagaInstance retried = new SagaInstance(
                            leasedSaga.id(),
                            leasedSaga.sagaType(),
                            leasedSaga.correlationId(),
                            leasedSaga.quoteId(),
                            leasedSaga.tenantId(),
                            SagaState.COMPENSATING,
                            leasedSaga.currentStep(),
                            leasedSaga.currentAttempt(),
                            compStep,
                            nextAttempt,
                            leasedSaga.completedSteps(),
                            leasedSaga.compensatedSteps(),
                            leasedSaga.skippedSteps(),
                            leasedSaga.version(),
                            nextDeadline,
                            null,
                            null,
                            null,
                            leasedSaga.payloadJson(),
                            timeoutError,
                            leasedSaga.createdAt(),
                            now,
                            null,
                            retryReadyAt
                    );
                    SagaInstance saved = repository.updateWithOptimisticLock(retried, leasedSaga.version());
                    repository.appendStepLog(stepEventLog(
                            saved, compStep, SagaStepDirection.COMPENSATION, compStep.compensationCommand(), null, compAttempt,
                            SagaStepOutcome.TIMED_OUT, causationId, timeoutError, null, now));
                    repository.appendStepLog(stepEventLog(
                            saved, compStep, SagaStepDirection.COMPENSATION, compStep.compensationCommand(), null, nextAttempt,
                            SagaStepOutcome.RETRY_SCHEDULED, causationId, null, "Backoff " + backoff, now));
                    if (!deferDispatch) {
                        dispatchCommand(saved, compStep, SagaStepDirection.COMPENSATION, nextAttempt, nextDeadline, causationId, now);
                    }
                    return saved;
                }

                return parkSaga(leasedSaga, compStep, SagaStepDirection.COMPENSATION, compAttempt,
                        timeoutError, causationId, true, now);
            }

            return leasedSaga;
        }
    }

    private SagaInstance handleForwardReply(SagaInstance saga, SagaStepReply reply) {
        Instant now = clock.instant();
        Q2rSagaStep step = reply.step();
        String causationId = blankToNull(reply.causationId());

        try (EventCorrelation.Scope _ = EventCorrelation.begin(saga.correlationId(), causationId)) {
            if (reply.status() == SagaStepReply.ReplyStatus.SUCCEEDED) {
                List<Q2rSagaStep> updatedCompleted = appendUnique(saga.completedSteps(), step);
                Optional<Q2rSagaStep> nextStepOpt = Q2rSagaDefinition.nextStep(step);

                if (nextStepOpt.isEmpty()) {
                    SagaInstance completed = new SagaInstance(
                            saga.id(),
                            saga.sagaType(),
                            saga.correlationId(),
                            saga.quoteId(),
                            saga.tenantId(),
                            SagaState.COMPLETED,
                            null,
                            0,
                            null,
                            0,
                            updatedCompleted,
                            saga.compensatedSteps(),
                            saga.skippedSteps(),
                            saga.version(),
                            null,
                            null,
                            null,
                            null,
                            saga.payloadJson(),
                            null,
                            saga.createdAt(),
                            now,
                            now
                    );
                    SagaInstance saved = repository.updateWithOptimisticLock(completed, saga.version());
                    repository.appendStepLog(stepEventLog(
                            saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), reply.commandId(),
                            reply.attempt(), SagaStepOutcome.SUCCEEDED, causationId, null, null, now));
                    return saved;
                }

                Q2rSagaStep nextStep = nextStepOpt.get();
                Instant nextDeadline = now.plus(properties.deadlineFor(nextStep));
                SagaInstance advanced = new SagaInstance(
                        saga.id(),
                        saga.sagaType(),
                        saga.correlationId(),
                        saga.quoteId(),
                        saga.tenantId(),
                        SagaState.RUNNING,
                        nextStep,
                        1,
                        null,
                        0,
                        updatedCompleted,
                        saga.compensatedSteps(),
                        saga.skippedSteps(),
                        saga.version(),
                        nextDeadline,
                        null,
                        null,
                        null,
                        saga.payloadJson(),
                        null,
                        saga.createdAt(),
                        now,
                        null
                );
                SagaInstance saved = repository.updateWithOptimisticLock(advanced, saga.version());
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), reply.commandId(),
                        reply.attempt(), SagaStepOutcome.SUCCEEDED, causationId, null, null, now));
                dispatchCommand(saved, nextStep, SagaStepDirection.FORWARD, 1, nextDeadline, causationId, now);
                return saved;
            }

            // Forward step REJECTED
            String errorMessage = blankToNull(reply.errorMessage()) != null
                    ? reply.errorMessage()
                    : "Step " + step.name() + " rejected";

            if (reply.retryable() && saga.currentAttempt() <= properties.getMaxRetries()) {
                int nextAttempt = saga.currentAttempt() + 1;
                Duration backoff = properties.backoffForAttempt(nextAttempt);
                boolean deferDispatch = backoff.compareTo(Duration.ZERO) > 0;
                Instant retryReadyAt = deferDispatch ? now.plus(backoff) : null;
                Instant nextDeadline = deferDispatch ? null : now.plus(properties.deadlineFor(step));
                SagaInstance retried = new SagaInstance(
                        saga.id(),
                        saga.sagaType(),
                        saga.correlationId(),
                        saga.quoteId(),
                        saga.tenantId(),
                        SagaState.RUNNING,
                        step,
                        nextAttempt,
                        null,
                        0,
                        saga.completedSteps(),
                        saga.compensatedSteps(),
                        saga.skippedSteps(),
                        saga.version(),
                        nextDeadline,
                        null,
                        null,
                        null,
                        saga.payloadJson(),
                        errorMessage,
                        saga.createdAt(),
                        now,
                        null,
                        retryReadyAt
                );
                SagaInstance saved = repository.updateWithOptimisticLock(retried, saga.version());
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), reply.commandId(),
                        reply.attempt(), SagaStepOutcome.REJECTED, causationId, errorMessage, null, now));
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), null,
                        nextAttempt, SagaStepOutcome.RETRY_SCHEDULED, causationId, null, "Backoff " + backoff, now));
                if (!deferDispatch) {
                    dispatchCommand(saved, step, SagaStepDirection.FORWARD, nextAttempt, nextDeadline, causationId, now);
                }
                return saved;
            }

            // Non-retryable or retries exhausted
            SagaInstance saved = transitionExhaustedForwardStep(saga, errorMessage, causationId, false, now);
            return saved;
        }
    }

    private SagaInstance handleCompensationReply(SagaInstance saga, SagaStepReply reply) {
        Instant now = clock.instant();
        Q2rSagaStep step = reply.step();
        String causationId = blankToNull(reply.causationId());

        try (EventCorrelation.Scope _ = EventCorrelation.begin(saga.correlationId(), causationId)) {
            if (reply.status() == SagaStepReply.ReplyStatus.SUCCEEDED) {
                List<Q2rSagaStep> updatedCompensated = appendUnique(saga.compensatedSteps(), step);
                Optional<Q2rSagaStep> nextCompOpt = Q2rSagaDefinition.nextCompensationStep(
                        step, saga.completedSteps(), updatedCompensated);

                if (nextCompOpt.isEmpty()) {
                    SagaInstance compensated = new SagaInstance(
                            saga.id(),
                            saga.sagaType(),
                            saga.correlationId(),
                            saga.quoteId(),
                            saga.tenantId(),
                            SagaState.COMPENSATED,
                            null,
                            0,
                            null,
                            0,
                            saga.completedSteps(),
                            updatedCompensated,
                            saga.skippedSteps(),
                            saga.version(),
                            null,
                            null,
                            null,
                            null,
                            saga.payloadJson(),
                            saga.lastError(),
                            saga.createdAt(),
                            now,
                            now
                    );
                    SagaInstance saved = repository.updateWithOptimisticLock(compensated, saga.version());
                    repository.appendStepLog(stepEventLog(
                            saved, step, SagaStepDirection.COMPENSATION, step.compensationCommand(), reply.commandId(),
                            reply.attempt(), SagaStepOutcome.COMPENSATED, causationId, null, null, now));
                    return saved;
                }

                Q2rSagaStep nextComp = nextCompOpt.get();
                Instant nextDeadline = now.plus(properties.deadlineFor(nextComp));
                SagaInstance continuing = new SagaInstance(
                        saga.id(),
                        saga.sagaType(),
                        saga.correlationId(),
                        saga.quoteId(),
                        saga.tenantId(),
                        SagaState.COMPENSATING,
                        saga.currentStep(),
                        saga.currentAttempt(),
                        nextComp,
                        1,
                        saga.completedSteps(),
                        updatedCompensated,
                        saga.skippedSteps(),
                        saga.version(),
                        nextDeadline,
                        null,
                        null,
                        null,
                        saga.payloadJson(),
                        saga.lastError(),
                        saga.createdAt(),
                        now,
                        null
                );
                SagaInstance saved = repository.updateWithOptimisticLock(continuing, saga.version());
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.COMPENSATION, step.compensationCommand(), reply.commandId(),
                        reply.attempt(), SagaStepOutcome.COMPENSATED, causationId, null, null, now));
                dispatchCommand(saved, nextComp, SagaStepDirection.COMPENSATION, 1, nextDeadline, causationId, now);
                return saved;
            }

            // Compensation REJECTED
            String errorMessage = blankToNull(reply.errorMessage()) != null
                    ? reply.errorMessage()
                    : "Compensation " + step.compensationCommand() + " rejected";

            if (reply.retryable() && saga.compensationAttempt() <= properties.getMaxRetries()) {
                int nextAttempt = saga.compensationAttempt() + 1;
                Duration backoff = properties.backoffForAttempt(nextAttempt);
                boolean deferDispatch = backoff.compareTo(Duration.ZERO) > 0;
                Instant retryReadyAt = deferDispatch ? now.plus(backoff) : null;
                Instant nextDeadline = deferDispatch ? null : now.plus(properties.deadlineFor(step));
                SagaInstance retried = new SagaInstance(
                        saga.id(),
                        saga.sagaType(),
                        saga.correlationId(),
                        saga.quoteId(),
                        saga.tenantId(),
                        SagaState.COMPENSATING,
                        saga.currentStep(),
                        saga.currentAttempt(),
                        step,
                        nextAttempt,
                        saga.completedSteps(),
                        saga.compensatedSteps(),
                        saga.skippedSteps(),
                        saga.version(),
                        nextDeadline,
                        null,
                        null,
                        null,
                        saga.payloadJson(),
                        errorMessage,
                        saga.createdAt(),
                        now,
                        null,
                        retryReadyAt
                );
                SagaInstance saved = repository.updateWithOptimisticLock(retried, saga.version());
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.COMPENSATION, step.compensationCommand(), reply.commandId(),
                        reply.attempt(), SagaStepOutcome.COMPENSATION_FAILED, causationId, errorMessage, null, now));
                repository.appendStepLog(stepEventLog(
                        saved, step, SagaStepDirection.COMPENSATION, step.compensationCommand(), null,
                        nextAttempt, SagaStepOutcome.RETRY_SCHEDULED, causationId, null, "Backoff " + backoff, now));
                if (!deferDispatch) {
                    dispatchCommand(saved, step, SagaStepDirection.COMPENSATION, nextAttempt, nextDeadline, causationId, now);
                }
                return saved;
            }

            // ADR-027 D-04 / D-05: failed compensation parks saga in NEEDS_ATTENTION (never dropped).
            SagaInstance saved = parkSaga(saga, step, SagaStepDirection.COMPENSATION, reply.attempt(),
                    errorMessage, causationId, false, now);
            return saved;
        }
    }

    private SagaInstance transitionExhaustedForwardStep(
            SagaInstance saga,
            String errorMessage,
            String causationId,
            boolean fromTimeout,
            Instant now
    ) {
        Q2rSagaStep step = saga.currentStep();
        int attempt = saga.currentAttempt();

        if (step.stepClass() == StepClass.COMPENSATABLE) {
            List<Q2rSagaStep> plan = Q2rSagaDefinition.compensationPlan(
                    step, saga.completedSteps(), saga.compensatedSteps());
            if (plan.isEmpty()) {
                return parkSaga(saga, step, SagaStepDirection.FORWARD, attempt, errorMessage, causationId, fromTimeout, now);
            }
            Q2rSagaStep firstCompStep = plan.get(0);
            Instant compDeadline = now.plus(properties.deadlineFor(firstCompStep));
            SagaInstance compensating = new SagaInstance(
                    saga.id(),
                    saga.sagaType(),
                    saga.correlationId(),
                    saga.quoteId(),
                    saga.tenantId(),
                    SagaState.COMPENSATING,
                    step,
                    attempt,
                    firstCompStep,
                    1,
                    saga.completedSteps(),
                    saga.compensatedSteps(),
                    saga.skippedSteps(),
                    saga.version(),
                    compDeadline,
                    null,
                    null,
                    null,
                    saga.payloadJson(),
                    errorMessage,
                    saga.createdAt(),
                    now,
                    null
            );
            SagaInstance saved = repository.updateWithOptimisticLock(compensating, saga.version());
            repository.appendStepLog(stepEventLog(
                    saved, step, SagaStepDirection.FORWARD, step.forwardCommand(), null, attempt,
                    fromTimeout ? SagaStepOutcome.TIMED_OUT : SagaStepOutcome.REJECTED,
                    causationId, errorMessage, null, now));
            repository.appendStepLog(stepEventLog(
                    saved, firstCompStep, SagaStepDirection.COMPENSATION, firstCompStep.compensationCommand(), null, 1,
                    SagaStepOutcome.COMPENSATION_STARTED, causationId, null,
                    "Reverse compensation plan: " + plan, now));
            dispatchCommand(saved, firstCompStep, SagaStepDirection.COMPENSATION, 1, compDeadline, causationId, now);
            return saved;
        }

        // PIVOT or RETRIABLE -> park in NEEDS_ATTENTION with zero automatic rollback (ADR-027 D-01/D-04).
        return parkSaga(saga, step, SagaStepDirection.FORWARD, attempt, errorMessage, causationId, fromTimeout, now);
    }

    private SagaInstance parkSaga(
            SagaInstance saga,
            Q2rSagaStep step,
            SagaStepDirection direction,
            int attempt,
            String errorMessage,
            String causationId,
            boolean fromTimeout,
            Instant now
    ) {
        SagaInstance parked = new SagaInstance(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                SagaState.NEEDS_ATTENTION,
                saga.currentStep(),
                saga.currentAttempt(),
                saga.compensationStep(),
                saga.compensationAttempt(),
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.version(),
                null,
                null,
                null,
                null,
                saga.payloadJson(),
                errorMessage,
                saga.createdAt(),
                now,
                null
        );
        SagaInstance saved = repository.updateWithOptimisticLock(parked, saga.version());
        String cmdName = direction == SagaStepDirection.COMPENSATION ? step.compensationCommand() : step.forwardCommand();
        SagaStepOutcome causeOutcome = fromTimeout
                ? SagaStepOutcome.TIMED_OUT
                : (direction == SagaStepDirection.COMPENSATION ? SagaStepOutcome.COMPENSATION_FAILED : SagaStepOutcome.REJECTED);
        repository.appendStepLog(stepEventLog(
                saved, step, direction, cmdName, null, attempt, causeOutcome, causationId, errorMessage, null, now));
        repository.appendStepLog(stepEventLog(
                saved, step, direction, cmdName, null, attempt, SagaStepOutcome.PARKED, causationId, errorMessage,
                "Parked in NEEDS_ATTENTION (ADR-027 D-04/D-05)", now));
        return saved;
    }

    private SagaInstance supplyMissingLineItemsAndResume(
            SagaInstance existing,
            QuoteAcceptedEvent repairedEvent,
            String causationId
    ) {
        Instant now = clock.instant();
        boolean contractRequired = contractRequirementPolicy.requiresContract(repairedEvent);
        Q2rSagaStep firstStep = Q2rSagaDefinition.firstApplicableStep(contractRequired);
        List<Q2rSagaStep> skippedSteps = contractRequired ? List.of() : List.of(Q2rSagaStep.CREATE_CONTRACT);
        Instant deadlineAt = now.plus(properties.deadlineFor(firstStep));

        SagaInstance resumed = new SagaInstance(
                existing.id(),
                existing.sagaType(),
                existing.correlationId(),
                existing.quoteId(),
                existing.tenantId(),
                SagaState.RUNNING,
                firstStep,
                1,
                null,
                0,
                existing.completedSteps(),
                existing.compensatedSteps(),
                skippedSteps,
                existing.version(),
                deadlineAt,
                null,
                null,
                null,
                serializeEvent(repairedEvent),
                null,
                existing.createdAt(),
                now,
                null
        );
        SagaInstance saved = repository.updateWithOptimisticLock(resumed, existing.version());
        repository.appendStepLog(lifecycleLog(
                saved, firstStep, SagaStepOutcome.HOLD_RELEASED, causationId, null,
                "Re-emitted QuoteAccepted supplied missing lineItems (ADR-024 D-04)", now));
        try (EventCorrelation.Scope _ = EventCorrelation.begin(saved.correlationId(), causationId)) {
            if (!contractRequired) {
                repository.appendStepLog(new SagaStepLogEntry(
                        UUID.randomUUID(),
                        saved.id(),
                        saved.tenantId(),
                        Q2rSagaStep.CREATE_CONTRACT,
                        Q2rSagaStep.CREATE_CONTRACT.stepClass(),
                        SagaStepDirection.FORWARD,
                        null,
                        null,
                        0,
                        SagaStepOutcome.SKIPPED,
                        saved.correlationId(),
                        causationId,
                        null,
                        null,
                        "Standard-terms quote does not require contract (ADR-024 D-03)",
                        now
                ));
            }
            dispatchCommand(saved, firstStep, SagaStepDirection.FORWARD, 1, deadlineAt, causationId, now);
        }
        return saved;
    }

    private void dispatchCommand(
            SagaInstance saga,
            Q2rSagaStep step,
            SagaStepDirection direction,
            int attempt,
            Instant deadlineAt,
            String causationId,
            Instant now
    ) {
        UUID commandId = UUID.randomUUID();
        String commandName = direction == SagaStepDirection.COMPENSATION
                ? step.compensationCommand()
                : step.forwardCommand();

        repository.appendStepLog(stepEventLog(
                saga, step, direction, commandName, commandId, attempt,
                SagaStepOutcome.DISPATCHED, causationId, null, null, now));

        SagaCommand command = new SagaCommand(
                commandId,
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                causationId,
                saga.tenantId(),
                step,
                direction,
                commandName,
                attempt,
                deadlineAt,
                saga.payloadJson()
        );
        commandPort.dispatch(command);
    }

    private SagaInstance reloadExistingOrFail(String quoteId, String tenantId) {
        SagaInstance existing = repository.findByTypeAndCorrelationId(Q2rSagaDefinition.SAGA_TYPE, quoteId)
                .orElseThrow(() -> new IllegalStateException(
                        "Concurrent insert conflicted for quoteId=" + quoteId + " but no existing row was found"));
        enforceTenantMatch(existing, tenantId);
        return existing;
    }

    private String serializeEvent(QuoteAcceptedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Failed to serialize QuoteAcceptedEvent", e);
        }
    }

    private boolean payloadHasLineItems(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return false;
        }
        try {
            QuoteAcceptedEvent event = objectMapper.readValue(payloadJson, QuoteAcceptedEvent.class);
            return hasNonEmptyLineItems(event);
        } catch (JsonProcessingException e) {
            log.warn("Could not deserialize saga payloadJson while validating lineItems: {}", e.getMessage());
            return false;
        }
    }

    private static boolean hasNonEmptyLineItems(QuoteAcceptedEvent event) {
        return event != null && event.getLineItems() != null && !event.getLineItems().isEmpty();
    }

    private static void enforceTenantMatch(SagaInstance saga, String callerTenantId) {
        if (!Objects.equals(saga.tenantId(), blankToNull(callerTenantId))) {
            throw new SagaTenantMismatchException(saga.id());
        }
    }

    private static SagaStepLogEntry stepEventLog(
            SagaInstance saga,
            Q2rSagaStep step,
            SagaStepDirection direction,
            String commandName,
            UUID commandId,
            int attempt,
            SagaStepOutcome outcome,
            String causationId,
            String errorMessage,
            String reason,
            Instant createdAt
    ) {
        return new SagaStepLogEntry(
                UUID.randomUUID(),
                saga.id(),
                saga.tenantId(),
                step,
                step.stepClass(),
                direction,
                commandName,
                commandId,
                attempt,
                outcome,
                saga.correlationId(),
                causationId,
                errorMessage,
                null,
                reason,
                createdAt
        );
    }

    private static SagaStepLogEntry lifecycleLog(
            SagaInstance saga,
            Q2rSagaStep step,
            SagaStepOutcome outcome,
            String causationId,
            String actor,
            String reason,
            Instant createdAt
    ) {
        Q2rSagaStep logStep = step != null ? step : Q2rSagaStep.SUBMIT_ORDER;
        return new SagaStepLogEntry(
                UUID.randomUUID(),
                saga.id(),
                saga.tenantId(),
                logStep,
                logStep.stepClass(),
                SagaStepDirection.LIFECYCLE,
                null,
                null,
                saga.currentAttempt(),
                outcome,
                saga.correlationId(),
                causationId,
                null,
                actor,
                reason,
                createdAt
        );
    }

    private static List<Q2rSagaStep> appendUnique(List<Q2rSagaStep> existing, Q2rSagaStep step) {
        if (existing.contains(step)) {
            return existing;
        }
        List<Q2rSagaStep> copy = new ArrayList<>(existing);
        copy.add(step);
        return List.copyOf(copy);
    }

    public static String replyInboxKey(UUID sagaId, SagaStepDirection direction, Q2rSagaStep step, int attempt) {
        return sagaId + ":" + direction.name() + ":" + step.name() + ":" + attempt;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
