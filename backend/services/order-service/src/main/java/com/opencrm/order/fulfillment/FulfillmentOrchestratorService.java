package com.opencrm.order.fulfillment;

import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.fulfillment.FulfillmentRepository.OrderLineSummary;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Direction;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Outcome;
import com.opencrm.order.saga.model.StepClass;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Per-line fulfillment orchestrator with ADR-027 Point of No Return (PNR) enforcement, reverse-order
 * compensations for pre-PNR failures, and {@code NEEDS_ATTENTION} parking for post-PNR or failed
 * compensations (DRG-466 / BC-08-03).
 */
public class FulfillmentOrchestratorService {

    private final FulfillmentRepository repository;
    private final FulfillmentStepPort stepPort;
    private final Clock clock;

    public FulfillmentOrchestratorService(
            FulfillmentRepository repository,
            FulfillmentStepPort stepPort,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.stepPort = Objects.requireNonNull(stepPort, "stepPort must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Starts per-line fulfillment idempotently on {@code (tenantId, orderLineId)}. Transitions the order line
     * from {@code PENDING} to {@code DISPATCHED}, persists {@link FulfillmentRequest}, appends the forward
     * dispatch log entry, and dispatches {@link FulfillmentStep#RESERVE_ENTITLEMENT}.
     */
    @Transactional
    public FulfillmentRequest startLineFulfillment(String tenantId, UUID orderId, UUID orderLineId) {
        String cleanTenant = requireTenant(tenantId);
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(orderLineId, "orderLineId must not be null");

        OrderLineSummary line = repository.findOrderLine(orderId, orderLineId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "OrderLine " + orderLineId + " not found for order " + orderId));
        if (line.tenantId() != null && !cleanTenant.equals(line.tenantId())) {
            throw new FulfillmentTenantMismatchException(orderLineId);
        }

        Optional<FulfillmentRequest> existing = repository.findByTenantAndLine(cleanTenant, orderLineId);
        if (existing.isPresent()) {
            return existing.get();
        }

        Instant now = clock.instant();
        FulfillmentStep firstStep = FulfillmentStep.RESERVE_ENTITLEMENT;
        FulfillmentRequest candidate = new FulfillmentRequest(
                UUID.randomUUID(),
                cleanTenant,
                orderId,
                orderLineId,
                FulfillmentSagaState.RUNNING,
                firstStep,
                null,
                null,
                0L,
                now,
                now
        );

        boolean inserted = repository.insertIfAbsent(candidate);
        if (!inserted) {
            return repository.findByTenantAndLine(cleanTenant, orderLineId)
                    .orElseThrow(() -> new IllegalStateException(
                            "FulfillmentRequest already exists but could not be loaded for line " + orderLineId));
        }

        if (line.state() == OrderLineState.PENDING) {
            repository.updateOrderLineState(orderLineId, OrderLineState.DISPATCHED, now);
        }

        appendLog(candidate, firstStep, Direction.FORWARD, Outcome.DISPATCHED, 1, "Started line fulfillment", now);
        dispatchCommand(candidate, firstStep, Direction.FORWARD, firstStep.forwardCommand(), 1);
        return candidate;
    }

    /**
     * Advances a running fulfillment request after {@code step} succeeds. When advancing to the
     * {@link StepClass#PIVOT} step ({@link FulfillmentStep#DISPATCH_ACTIVATION}), atomically stamps
     * {@code pnr_crossed_at} on both {@code orders.fulfillment_requests} and {@code orders.order_lines}
     * at dispatch time (ADR-027 D-02).
     */
    @Transactional
    public FulfillmentRequest handleStepSuccess(
            String tenantId,
            UUID fulfillmentRequestId,
            FulfillmentStep step,
            String detail) {
        String cleanTenant = requireTenant(tenantId);
        Objects.requireNonNull(fulfillmentRequestId, "fulfillmentRequestId must not be null");
        Objects.requireNonNull(step, "step must not be null");

        FulfillmentRequest current = loadForTenant(cleanTenant, fulfillmentRequestId);
        if (current.lineState() == FulfillmentSagaState.DELIVERED && step == FulfillmentStep.CONFIRM_DELIVERY) {
            return current;
        }
        if (current.lineState() != FulfillmentSagaState.RUNNING || current.currentStep() != step) {
            throw new IllegalStateException("Cannot record step success for " + step + " when request "
                    + fulfillmentRequestId + " is in state " + current.lineState() + " at step " + current.currentStep());
        }

        Instant now = clock.instant();
        appendLog(current, step, Direction.FORWARD, Outcome.SUCCEEDED, 1, detail, now);

        Optional<FulfillmentStep> nextOpt = step.nextStep();
        if (nextOpt.isEmpty()) {
            FulfillmentRequest delivered = repository.updateWithOptimisticLock(
                    new FulfillmentRequest(
                            current.id(),
                            current.tenantId(),
                            current.orderId(),
                            current.orderLineId(),
                            FulfillmentSagaState.DELIVERED,
                            null,
                            current.pnrCrossedAt(),
                            null,
                            current.version(),
                            current.createdAt(),
                            now
                    ),
                    current.version()
            );
            repository.updateOrderLineState(current.orderLineId(), OrderLineState.DELIVERED, now);
            return delivered;
        }

        FulfillmentStep nextStep = nextOpt.get();
        Instant pnrAt = current.pnrCrossedAt();
        if (nextStep.stepClass() == StepClass.PIVOT && pnrAt == null) {
            pnrAt = now;
            repository.stampOrderLinePnr(current.orderLineId(), pnrAt, nextStep, now);
        }

        FulfillmentRequest advanced = repository.updateWithOptimisticLock(
                new FulfillmentRequest(
                        current.id(),
                        current.tenantId(),
                        current.orderId(),
                        current.orderLineId(),
                        FulfillmentSagaState.RUNNING,
                        nextStep,
                        pnrAt,
                        current.failureReason(),
                        current.version(),
                        current.createdAt(),
                        now
                ),
                current.version()
        );
        appendLog(advanced, nextStep, Direction.FORWARD, Outcome.DISPATCHED, 1,
                pnrAt != null && current.pnrCrossedAt() == null ? "PNR crossed on pivot dispatch" : null, now);
        dispatchCommand(advanced, nextStep, Direction.FORWARD, nextStep.forwardCommand(), 1);
        return advanced;
    }

    /**
     * Handles a failure of {@code step}.
     * <ul>
     *   <li>Pre-PNR ({@code pnr_crossed_at == null}): starts reverse-order compensation across all previously
     *       succeeded {@link StepClass#COMPENSATABLE} steps (or marks {@code COMPENSATED} + {@code CANCELLED}
     *       immediately when no earlier compensatable step succeeded).</li>
     *   <li>Post-PNR ({@code pnr_crossed_at != null}, pivot, or retriable step): NEVER compensates or auto-rolls back;
     *       parks immediately in {@link FulfillmentSagaState#NEEDS_ATTENTION} (ADR-027 D-02 &amp; D-04).</li>
     * </ul>
     */
    @Transactional
    public FulfillmentRequest handleStepFailure(
            String tenantId,
            UUID fulfillmentRequestId,
            FulfillmentStep step,
            boolean retryable,
            String reason) {
        String cleanTenant = requireTenant(tenantId);
        Objects.requireNonNull(fulfillmentRequestId, "fulfillmentRequestId must not be null");
        Objects.requireNonNull(step, "step must not be null");
        String cleanReason = (reason == null || reason.isBlank()) ? "Step " + step + " failed" : reason.strip();

        FulfillmentRequest current = loadForTenant(cleanTenant, fulfillmentRequestId);
        if (current.lineState() != FulfillmentSagaState.RUNNING || current.currentStep() != step) {
            throw new IllegalStateException("Cannot record step failure for " + step + " when request "
                    + fulfillmentRequestId + " is in state " + current.lineState() + " at step " + current.currentStep());
        }

        Instant now = clock.instant();
        appendLog(current, step, Direction.FORWARD, Outcome.FAILED, 1, cleanReason, now);

        // Post-PNR (or pivot/retriable): NEVER compensate or auto-rollback -> park in NEEDS_ATTENTION.
        if (current.pnrCrossed() || step.stepClass() != StepClass.COMPENSATABLE) {
            FulfillmentRequest parked = repository.updateWithOptimisticLock(
                    new FulfillmentRequest(
                            current.id(),
                            current.tenantId(),
                            current.orderId(),
                            current.orderLineId(),
                            FulfillmentSagaState.NEEDS_ATTENTION,
                            step,
                            current.pnrCrossedAt(),
                            cleanReason,
                            current.version(),
                            current.createdAt(),
                            now
                    ),
                    current.version()
            );
            repository.updateOrderLineState(current.orderLineId(), OrderLineState.FAILED, now);
            return parked;
        }

        // Pre-PNR: reverse-order compensation across all previously succeeded COMPENSATABLE steps.
        List<FulfillmentStep> toCompensate = uncompensatedSucceededStepsInReverseOrder(current.id());
        if (toCompensate.isEmpty()) {
            appendLog(current, step, Direction.COMPENSATION, Outcome.NO_OP, 1,
                    "No earlier compensatable step applied; compensation is an idempotent no-op", now);
            FulfillmentRequest compensated = repository.updateWithOptimisticLock(
                    new FulfillmentRequest(
                            current.id(),
                            current.tenantId(),
                            current.orderId(),
                            current.orderLineId(),
                            FulfillmentSagaState.COMPENSATED,
                            null,
                            null,
                            cleanReason,
                            current.version(),
                            current.createdAt(),
                            now
                    ),
                    current.version()
            );
            repository.updateOrderLineState(current.orderLineId(), OrderLineState.CANCELLED, now);
            return compensated;
        }

        FulfillmentStep firstUndo = toCompensate.getFirst();
        FulfillmentRequest compensating = repository.updateWithOptimisticLock(
                new FulfillmentRequest(
                        current.id(),
                        current.tenantId(),
                        current.orderId(),
                        current.orderLineId(),
                        FulfillmentSagaState.COMPENSATING,
                        firstUndo,
                        null,
                        cleanReason,
                        current.version(),
                        current.createdAt(),
                        now
                ),
                current.version()
        );
        appendLog(compensating, firstUndo, Direction.COMPENSATION, Outcome.DISPATCHED, 1,
                "Compensating pre-PNR step after failure at " + step, now);
        dispatchCommand(compensating, firstUndo, Direction.COMPENSATION, firstUndo.compensationCommand(), 1);
        return compensating;
    }

    /**
     * Processes the reply of a reverse-order compensation command. Succeeding advances to the next earlier
     * compensatable step (or marks {@code COMPENSATED} + {@code OrderLineState.CANCELLED} when done);
     * failing parks in {@code NEEDS_ATTENTION} so no compensation is ever dropped (ADR-027 D-04 &amp; D-05).
     */
    @Transactional
    public FulfillmentRequest handleCompensationResult(
            String tenantId,
            UUID fulfillmentRequestId,
            FulfillmentStep step,
            boolean succeeded,
            String detail) {
        String cleanTenant = requireTenant(tenantId);
        Objects.requireNonNull(fulfillmentRequestId, "fulfillmentRequestId must not be null");
        Objects.requireNonNull(step, "step must not be null");

        FulfillmentRequest current = loadForTenant(cleanTenant, fulfillmentRequestId);
        if (current.lineState() != FulfillmentSagaState.COMPENSATING || current.currentStep() != step) {
            throw new IllegalStateException("Cannot record compensation result for " + step + " when request "
                    + fulfillmentRequestId + " is in state " + current.lineState() + " at step " + current.currentStep());
        }

        Instant now = clock.instant();
        if (!succeeded) {
            String reason = "Compensation " + step.compensationCommand() + " failed"
                    + (detail != null && !detail.isBlank() ? ": " + detail.strip() : "");
            appendLog(current, step, Direction.COMPENSATION, Outcome.FAILED, 1, reason, now);
            FulfillmentRequest parked = repository.updateWithOptimisticLock(
                    new FulfillmentRequest(
                            current.id(),
                            current.tenantId(),
                            current.orderId(),
                            current.orderLineId(),
                            FulfillmentSagaState.NEEDS_ATTENTION,
                            step,
                            current.pnrCrossedAt(),
                            reason,
                            current.version(),
                            current.createdAt(),
                            now
                    ),
                    current.version()
            );
            repository.updateOrderLineState(current.orderLineId(), OrderLineState.FAILED, now);
            return parked;
        }

        appendLog(current, step, Direction.COMPENSATION, Outcome.COMPENSATED, 1, detail, now);
        List<FulfillmentStep> remaining = uncompensatedSucceededStepsInReverseOrder(current.id());
        if (remaining.isEmpty()) {
            FulfillmentRequest compensated = repository.updateWithOptimisticLock(
                    new FulfillmentRequest(
                            current.id(),
                            current.tenantId(),
                            current.orderId(),
                            current.orderLineId(),
                            FulfillmentSagaState.COMPENSATED,
                            null,
                            null,
                            current.failureReason(),
                            current.version(),
                            current.createdAt(),
                            now
                    ),
                    current.version()
            );
            repository.updateOrderLineState(current.orderLineId(), OrderLineState.CANCELLED, now);
            return compensated;
        }

        FulfillmentStep nextUndo = remaining.getFirst();
        FulfillmentRequest nextComp = repository.updateWithOptimisticLock(
                new FulfillmentRequest(
                        current.id(),
                        current.tenantId(),
                        current.orderId(),
                        current.orderLineId(),
                        FulfillmentSagaState.COMPENSATING,
                        nextUndo,
                        null,
                        current.failureReason(),
                        current.version(),
                        current.createdAt(),
                        now
                ),
                current.version()
        );
        appendLog(nextComp, nextUndo, Direction.COMPENSATION, Outcome.DISPATCHED, 1,
                "Continuing reverse-order compensation", now);
        dispatchCommand(nextComp, nextUndo, Direction.COMPENSATION, nextUndo.compensationCommand(), 1);
        return nextComp;
    }

    @Transactional(readOnly = true)
    public FulfillmentRequest getRequest(String tenantId, UUID fulfillmentRequestId) {
        return loadForTenant(requireTenant(tenantId), fulfillmentRequestId);
    }

    @Transactional(readOnly = true)
    public List<FulfillmentStepLogEntry> getStepLog(String tenantId, UUID fulfillmentRequestId) {
        loadForTenant(requireTenant(tenantId), fulfillmentRequestId);
        return repository.findStepLog(fulfillmentRequestId);
    }

    private FulfillmentRequest loadForTenant(String tenantId, UUID fulfillmentRequestId) {
        FulfillmentRequest found = repository.findById(fulfillmentRequestId)
                .orElseThrow(() -> new IllegalArgumentException("FulfillmentRequest not found: " + fulfillmentRequestId));
        if (!tenantId.equals(found.tenantId())) {
            throw new FulfillmentTenantMismatchException(fulfillmentRequestId);
        }
        return found;
    }

    private List<FulfillmentStep> uncompensatedSucceededStepsInReverseOrder(UUID fulfillmentRequestId) {
        List<FulfillmentStepLogEntry> entries = repository.findStepLog(fulfillmentRequestId);
        Set<FulfillmentStep> succeeded = new LinkedHashSet<>();
        Set<FulfillmentStep> compensated = new LinkedHashSet<>();
        for (FulfillmentStepLogEntry entry : entries) {
            if (entry.direction() == Direction.FORWARD
                    && entry.outcome() == Outcome.SUCCEEDED
                    && entry.stepClass() == StepClass.COMPENSATABLE) {
                succeeded.add(entry.step());
            } else if (entry.direction() == Direction.COMPENSATION
                    && (entry.outcome() == Outcome.COMPENSATED || entry.outcome() == Outcome.NO_OP)) {
                compensated.add(entry.step());
            }
        }
        List<FulfillmentStep> ordered = new ArrayList<>(succeeded);
        List<FulfillmentStep> reverse = new ArrayList<>();
        for (int i = ordered.size() - 1; i >= 0; i--) {
            FulfillmentStep candidate = ordered.get(i);
            if (!compensated.contains(candidate)) {
                reverse.add(candidate);
            }
        }
        return reverse;
    }

    private void appendLog(
            FulfillmentRequest request,
            FulfillmentStep step,
            Direction direction,
            Outcome outcome,
            int attempt,
            String detail,
            Instant recordedAt) {
        repository.appendStepLog(new FulfillmentStepLogEntry(
                UUID.randomUUID(),
                request.tenantId(),
                request.id(),
                step,
                step.stepClass(),
                direction,
                outcome,
                attempt,
                detail,
                recordedAt
        ));
    }

    private void dispatchCommand(
            FulfillmentRequest request,
            FulfillmentStep step,
            Direction direction,
            String commandName,
            int attempt) {
        stepPort.dispatch(new FulfillmentStepPort.Command(
                UUID.randomUUID(),
                request.tenantId(),
                request.orderId(),
                request.orderLineId(),
                request.id(),
                step,
                direction,
                commandName,
                attempt
        ));
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        return tenantId.strip();
    }
}
