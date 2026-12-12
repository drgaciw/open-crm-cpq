package com.opencrm.order.fulfillment;

import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.fulfillment.FulfillmentRepository.OrderLineSummary;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Direction;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Outcome;
import com.opencrm.order.saga.model.Q2rSagaDefinition;
import com.opencrm.order.saga.model.StepClass;
import com.opencrm.order.saga.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-466 FulfillmentOrchestratorService & ADR-027 step-class unit tests")
class FulfillmentOrchestratorServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private MutableClock clock;
    private InMemoryFulfillmentRepository repository;
    private RecordingStepPort stepPort;
    private FulfillmentOrchestratorService orchestrator;
    private UUID orderId;
    private UUID lineId;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-11T12:00:00Z"));
        repository = new InMemoryFulfillmentRepository();
        stepPort = new RecordingStepPort();
        orchestrator = new FulfillmentOrchestratorService(repository, stepPort, clock);
        orderId = UUID.randomUUID();
        lineId = UUID.randomUUID();
        repository.seedLine(orderId, lineId, TENANT_A, OrderLineState.PENDING);
    }

    @Test
    @DisplayName("ADR-025 / ADR-027 fitness: every FulfillmentStep declares a valid StepClass and compensation")
    void fulfillmentStepsSatisfyAdr027Invariants() {
        List<FulfillmentStep> steps = FulfillmentStep.orderedSteps();
        assertThat(steps).containsExactly(
                FulfillmentStep.RESERVE_ENTITLEMENT,
                FulfillmentStep.PROVISION_TENANT_RESOURCE,
                FulfillmentStep.DISPATCH_ACTIVATION,
                FulfillmentStep.CONFIRM_DELIVERY
        );
        Q2rSagaDefinition.validateStepDefinitions(steps);

        assertThat(FulfillmentStep.RESERVE_ENTITLEMENT.stepClass()).isEqualTo(StepClass.COMPENSATABLE);
        assertThat(FulfillmentStep.RESERVE_ENTITLEMENT.compensationCommand()).isEqualTo("RELEASE_ENTITLEMENT");
        assertThat(FulfillmentStep.PROVISION_TENANT_RESOURCE.stepClass()).isEqualTo(StepClass.COMPENSATABLE);
        assertThat(FulfillmentStep.PROVISION_TENANT_RESOURCE.compensationCommand()).isEqualTo("DEPROVISION_TENANT_RESOURCE");
        assertThat(FulfillmentStep.DISPATCH_ACTIVATION.stepClass()).isEqualTo(StepClass.PIVOT);
        assertThat(FulfillmentStep.DISPATCH_ACTIVATION.compensationCommand()).isNull();
        assertThat(FulfillmentStep.CONFIRM_DELIVERY.stepClass()).isEqualTo(StepClass.RETRIABLE);
        assertThat(FulfillmentStep.CONFIRM_DELIVERY.compensationCommand()).isNull();
    }

    @Test
    @DisplayName("happy path advances through all 4 steps, stamps PNR on DISPATCH_ACTIVATION dispatch, ends DELIVERED")
    void happyPathAdvancesAllStepsStampsPnrAndDelivers() {
        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        assertThat(started.lineState()).isEqualTo(FulfillmentSagaState.RUNNING);
        assertThat(started.currentStep()).isEqualTo(FulfillmentStep.RESERVE_ENTITLEMENT);
        assertThat(started.pnrCrossedAt()).isNull();
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.DISPATCHED);

        // Idempotent re-start returns same request without re-dispatching
        FulfillmentRequest duplicateStart = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        assertThat(duplicateStart.id()).isEqualTo(started.id());
        assertThat(stepPort.commands).hasSize(1);

        clock.advance(Duration.ofSeconds(10));
        FulfillmentRequest step2 = orchestrator.handleStepSuccess(
                TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "entitlement reserved");
        assertThat(step2.currentStep()).isEqualTo(FulfillmentStep.PROVISION_TENANT_RESOURCE);
        assertThat(step2.pnrCrossedAt()).isNull();
        assertThat(repository.line(lineId).pnrCrossedAt()).isNull();

        clock.advance(Duration.ofSeconds(10));
        Instant pnrMoment = clock.instant();
        FulfillmentRequest step3 = orchestrator.handleStepSuccess(
                TENANT_A, started.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, "tenant provisioned");
        assertThat(step3.currentStep()).isEqualTo(FulfillmentStep.DISPATCH_ACTIVATION);
        assertThat(step3.pnrCrossedAt()).isEqualTo(pnrMoment);
        assertThat(repository.line(lineId).pnrCrossedAt()).isEqualTo(pnrMoment);
        assertThat(repository.line(lineId).pnrStep()).isEqualTo("DISPATCH_ACTIVATION");

        clock.advance(Duration.ofSeconds(10));
        FulfillmentRequest step4 = orchestrator.handleStepSuccess(
                TENANT_A, started.id(), FulfillmentStep.DISPATCH_ACTIVATION, "activation dispatched");
        assertThat(step4.currentStep()).isEqualTo(FulfillmentStep.CONFIRM_DELIVERY);
        assertThat(step4.pnrCrossedAt()).isEqualTo(pnrMoment);

        clock.advance(Duration.ofSeconds(10));
        FulfillmentRequest delivered = orchestrator.handleStepSuccess(
                TENANT_A, started.id(), FulfillmentStep.CONFIRM_DELIVERY, "delivery confirmed");
        assertThat(delivered.lineState()).isEqualTo(FulfillmentSagaState.DELIVERED);
        assertThat(delivered.currentStep()).isNull();
        assertThat(delivered.pnrCrossedAt()).isEqualTo(pnrMoment);
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.DELIVERED);
        assertThat(stepPort.commands).extracting(FulfillmentStepPort.Command::commandName).containsExactly(
                "RESERVE_ENTITLEMENT",
                "PROVISION_TENANT_RESOURCE",
                "DISPATCH_ACTIVATION",
                "CONFIRM_DELIVERY"
        );
    }

    @Test
    @DisplayName("pre-PNR failure at step 2 triggers reverse compensation of step 1 -> COMPENSATED & CANCELLED")
    void prePnrFailureTriggersReverseCompensationAndCancelsLine() {
        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        orchestrator.handleStepSuccess(TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "ok");

        FulfillmentRequest compensating = orchestrator.handleStepFailure(
                TENANT_A, started.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, false, "quota exhausted");
        assertThat(compensating.lineState()).isEqualTo(FulfillmentSagaState.COMPENSATING);
        assertThat(compensating.currentStep()).isEqualTo(FulfillmentStep.RESERVE_ENTITLEMENT);
        assertThat(compensating.pnrCrossedAt()).isNull();
        assertThat(stepPort.commands.getLast().direction()).isEqualTo(Direction.COMPENSATION);
        assertThat(stepPort.commands.getLast().commandName()).isEqualTo("RELEASE_ENTITLEMENT");

        FulfillmentRequest compensated = orchestrator.handleCompensationResult(
                TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, true, "entitlement released");
        assertThat(compensated.lineState()).isEqualTo(FulfillmentSagaState.COMPENSATED);
        assertThat(compensated.currentStep()).isNull();
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.CANCELLED);
    }

    @Test
    @DisplayName("pre-PNR failure at step 1 records idempotent NO_OP compensation and marks COMPENSATED")
    void prePnrFailureAtFirstStepIsNoOpCompensation() {
        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);

        FulfillmentRequest compensated = orchestrator.handleStepFailure(
                TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, false, "entitlement service rejected");
        assertThat(compensated.lineState()).isEqualTo(FulfillmentSagaState.COMPENSATED);
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.CANCELLED);
        assertThat(orchestrator.getStepLog(TENANT_A, started.id()))
                .anyMatch(e -> e.direction() == Direction.COMPENSATION && e.outcome() == Outcome.NO_OP);
    }

    @Test
    @DisplayName("failed compensation parks in NEEDS_ATTENTION and is never dropped")
    void failedCompensationParksInNeedsAttention() {
        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        orchestrator.handleStepSuccess(TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "ok");
        orchestrator.handleStepFailure(
                TENANT_A, started.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, false, "provision failed");

        FulfillmentRequest parked = orchestrator.handleCompensationResult(
                TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, false, "release timed out");
        assertThat(parked.lineState()).isEqualTo(FulfillmentSagaState.NEEDS_ATTENTION);
        assertThat(parked.currentStep()).isEqualTo(FulfillmentStep.RESERVE_ENTITLEMENT);
        assertThat(parked.failureReason()).contains("RELEASE_ENTITLEMENT").contains("release timed out");
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.FAILED);
    }

    @Test
    @DisplayName("post-PNR failure at CONFIRM_DELIVERY parks in NEEDS_ATTENTION with ZERO compensations dispatched")
    void postPnrFailureParksWithoutCompensation() {
        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        orchestrator.handleStepSuccess(TENANT_A, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "ok");
        orchestrator.handleStepSuccess(TENANT_A, started.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, "ok");
        orchestrator.handleStepSuccess(TENANT_A, started.id(), FulfillmentStep.DISPATCH_ACTIVATION, "ok");
        int commandsBeforeFailure = stepPort.commands.size();

        FulfillmentRequest parked = orchestrator.handleStepFailure(
                TENANT_A, started.id(), FulfillmentStep.CONFIRM_DELIVERY, true, "delivery ack timeout");
        assertThat(parked.lineState()).isEqualTo(FulfillmentSagaState.NEEDS_ATTENTION);
        assertThat(parked.currentStep()).isEqualTo(FulfillmentStep.CONFIRM_DELIVERY);
        assertThat(parked.pnrCrossedAt()).isNotNull();
        assertThat(parked.failureReason()).isEqualTo("delivery ack timeout");
        assertThat(repository.line(lineId).state()).isEqualTo(OrderLineState.FAILED);
        assertThat(stepPort.commands).hasSize(commandsBeforeFailure);
        assertThat(stepPort.commands).noneMatch(cmd -> cmd.direction() == Direction.COMPENSATION);
    }

    @Test
    @DisplayName("cross-tenant start or advance is refused with FulfillmentTenantMismatchException")
    void crossTenantOperationsAreRefused() {
        assertThatThrownBy(() -> orchestrator.startLineFulfillment(TENANT_B, orderId, lineId))
                .isInstanceOf(FulfillmentTenantMismatchException.class);

        FulfillmentRequest started = orchestrator.startLineFulfillment(TENANT_A, orderId, lineId);
        assertThatThrownBy(() -> orchestrator.handleStepSuccess(
                TENANT_B, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "hijack"))
                .isInstanceOf(FulfillmentTenantMismatchException.class);
        assertThatThrownBy(() -> orchestrator.handleStepFailure(
                TENANT_B, started.id(), FulfillmentStep.RESERVE_ENTITLEMENT, false, "hijack"))
                .isInstanceOf(FulfillmentTenantMismatchException.class);
        assertThatThrownBy(() -> orchestrator.getRequest(TENANT_B, started.id()))
                .isInstanceOf(FulfillmentTenantMismatchException.class);
    }

    private static final class RecordingStepPort implements FulfillmentStepPort {
        final List<Command> commands = new ArrayList<>();

        @Override
        public void dispatch(Command command) {
            commands.add(command);
        }
    }

    private static final class InMemoryFulfillmentRepository implements FulfillmentRepository {
        private final Map<UUID, OrderLineSummary> lines = new HashMap<>();
        private final Map<UUID, FulfillmentRequest> requests = new HashMap<>();
        private final Map<String, UUID> byTenantLine = new HashMap<>();
        private final List<FulfillmentStepLogEntry> logs = new ArrayList<>();

        void seedLine(UUID orderId, UUID lineId, String tenantId, OrderLineState state) {
            lines.put(lineId, new OrderLineSummary(lineId, orderId, tenantId, state, null, null));
        }

        OrderLineSummary line(UUID lineId) {
            return lines.get(lineId);
        }

        @Override
        public Optional<OrderLineSummary> findOrderLine(UUID orderId, UUID orderLineId) {
            OrderLineSummary found = lines.get(orderLineId);
            return found != null && found.orderId().equals(orderId) ? Optional.of(found) : Optional.empty();
        }

        @Override
        public boolean insertIfAbsent(FulfillmentRequest request) {
            String key = request.tenantId() + "|" + request.orderLineId();
            if (byTenantLine.containsKey(key)) {
                return false;
            }
            byTenantLine.put(key, request.id());
            requests.put(request.id(), request);
            return true;
        }

        @Override
        public Optional<FulfillmentRequest> findById(UUID id) {
            return Optional.ofNullable(requests.get(id));
        }

        @Override
        public Optional<FulfillmentRequest> findByTenantAndLine(String tenantId, UUID orderLineId) {
            UUID id = byTenantLine.get(tenantId + "|" + orderLineId);
            return id == null ? Optional.empty() : Optional.ofNullable(requests.get(id));
        }

        @Override
        public FulfillmentRequest updateWithOptimisticLock(FulfillmentRequest request, long expectedVersion) {
            FulfillmentRequest existing = requests.get(request.id());
            if (existing == null || existing.version() != expectedVersion) {
                throw new FulfillmentOptimisticLockException(request.id(), expectedVersion);
            }
            FulfillmentRequest updated = new FulfillmentRequest(
                    request.id(), request.tenantId(), request.orderId(), request.orderLineId(),
                    request.lineState(), request.currentStep(), request.pnrCrossedAt(),
                    request.failureReason(), expectedVersion + 1, request.createdAt(), request.updatedAt());
            requests.put(updated.id(), updated);
            return updated;
        }

        @Override
        public void appendStepLog(FulfillmentStepLogEntry entry) {
            logs.add(entry);
        }

        @Override
        public List<FulfillmentStepLogEntry> findStepLog(UUID fulfillmentRequestId) {
            return logs.stream()
                    .filter(e -> e.fulfillmentRequestId().equals(fulfillmentRequestId))
                    .sorted(Comparator.comparing(FulfillmentStepLogEntry::recordedAt))
                    .toList();
        }

        @Override
        public void updateOrderLineState(UUID orderLineId, OrderLineState newState, Instant updatedAt) {
            OrderLineSummary prev = lines.get(orderLineId);
            lines.put(orderLineId, new OrderLineSummary(
                    prev.id(), prev.orderId(), prev.tenantId(), newState, prev.pnrCrossedAt(), prev.pnrStep()));
        }

        @Override
        public void stampOrderLinePnr(UUID orderLineId, Instant pnrCrossedAt, FulfillmentStep pnrStep, Instant updatedAt) {
            OrderLineSummary prev = lines.get(orderLineId);
            lines.put(orderLineId, new OrderLineSummary(
                    prev.id(), prev.orderId(), prev.tenantId(), prev.state(),
                    prev.pnrCrossedAt() != null ? prev.pnrCrossedAt() : pnrCrossedAt,
                    prev.pnrStep() != null ? prev.pnrStep() : pnrStep.name()));
        }
    }
}
