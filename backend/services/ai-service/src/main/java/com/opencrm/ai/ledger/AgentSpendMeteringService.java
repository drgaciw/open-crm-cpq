package com.opencrm.ai.ledger;

import com.opencrm.ai.ledger.AgentSpendReservationRepository.AgentSpendReservationRow;
import com.opencrm.ai.ledger.AgentSpendReservationRepository.SpendReservationStatus;
import com.opencrm.ai.ledger.AgentSpendTariff.MeteredCost;
import com.opencrm.ai.ledger.DataUseScopePolicy.EligibilityResult;
import com.opencrm.ai.ledger.DataUseScopePolicy.RouteDataPolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-523 (BC-20-06, A7.1, A7.3, A7.4) atomic budget reservation, exact BigDecimal metering,
 * timeout reconciliation ({@code UNCERTAIN_HELD}), saturation audit recording, and data-use route gating.
 */
@Service
public class AgentSpendMeteringService {

    public static final String BUDGET_CAP_EXCEEDED = "BUDGET_CAP_EXCEEDED";
    public static final String PROVIDER_TIMEOUT_HELD = "PROVIDER_TIMEOUT_RECONCILIATION_REQUIRED";

    private final AgentSpendReservationRepository repository;
    private final Clock clock;
    private final ConcurrentHashMap<String, Object> tenantLocks = new ConcurrentHashMap<>();

    @Autowired
    public AgentSpendMeteringService(AgentSpendReservationRepository repository, ObjectProvider<Clock> clock) {
        this(repository, clock == null ? Clock.systemUTC() : clock.getIfAvailable(Clock::systemUTC));
    }

    public AgentSpendMeteringService(AgentSpendReservationRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public record SpendReservationRequest(
            String tenantId,
            String taskId,
            String idempotencyKey,
            String routeKey,
            String providerKind,
            AgentSpendTariff tariff,
            long sharedInputTokens,
            long questionTokens,
            long outputTokens,
            BigDecimal estimatedGatewayFeeUsd,
            String dataScope) {
    }

    public record SpendReservationOutcome(
            boolean permitted,
            AgentSpendReservationRow reservation,
            String denialReason) {

        public static SpendReservationOutcome reserved(AgentSpendReservationRow row) {
            return new SpendReservationOutcome(true, row, null);
        }

        public static SpendReservationOutcome denied(AgentSpendReservationRow row, String reason) {
            return new SpendReservationOutcome(false, row, reason);
        }
    }

    /**
     * Atomically enforces data-use eligibility, idempotency, and tenant budget cap BEFORE provider dispatch.
     * Under a concurrent multi-worker race for the last permitted call, at most one reservation wins.
     */
    @Transactional
    public SpendReservationOutcome reserveBeforeDispatch(
            SpendReservationRequest request,
            RouteDataPolicy routePolicy,
            BigDecimal tenantBudgetCapUsd) {
        validateRequest(request);
        String tenant = request.tenantId().strip();
        String idemKey = request.idempotencyKey().strip();
        MeteredCost metered = request.tariff().meter(
                request.sharedInputTokens(),
                request.questionTokens(),
                request.outputTokens(),
                request.estimatedGatewayFeeUsd());

        Object monitor = tenantLocks.computeIfAbsent(tenant, ignored -> new Object());
        synchronized (monitor) {
            repository.acquireTenantBudgetLock(tenant);

            Optional<AgentSpendReservationRow> existing = repository.findByIdempotencyKey(tenant, idemKey);
            if (existing.isPresent()) {
                AgentSpendReservationRow row = existing.get();
                boolean allowed = row.status() == SpendReservationStatus.RESERVED
                        || row.status() == SpendReservationStatus.SETTLED;
                return new SpendReservationOutcome(allowed, row, row.denialReason());
            }

            Instant now = now();
            EligibilityResult eligibility = DataUseScopePolicy.checkEligibility(request.dataScope(), routePolicy);
            if (!eligibility.eligible()) {
                AgentSpendReservationRow deniedRow = new AgentSpendReservationRow(
                        UUID.randomUUID(), tenant, request.taskId().strip(), idemKey,
                        request.routeKey().strip(), request.providerKind().strip(),
                        request.tariff().tariffVersion(), request.tariff().currency(),
                        metered.sharedInputTokens(), metered.questionTokens(),
                        metered.inputTokens(), metered.outputTokens(),
                        metered.directCostUsd(), null, metered.gatewayFeeUsd(),
                        SpendReservationStatus.DENIED, request.dataScope().strip(),
                        eligibility.denialReason(), now, now);
                repository.insert(deniedRow);
                return SpendReservationOutcome.denied(deniedRow, eligibility.denialReason());
            }

            BigDecimal committedAndHeld = repository.sumCommittedAndHeldSpendUsd(tenant);
            if (tenantBudgetCapUsd != null
                    && committedAndHeld.add(metered.totalCostWithFeesUsd()).compareTo(tenantBudgetCapUsd) > 0) {
                AgentSpendReservationRow deniedRow = new AgentSpendReservationRow(
                        UUID.randomUUID(), tenant, request.taskId().strip(), idemKey,
                        request.routeKey().strip(), request.providerKind().strip(),
                        request.tariff().tariffVersion(), request.tariff().currency(),
                        metered.sharedInputTokens(), metered.questionTokens(),
                        metered.inputTokens(), metered.outputTokens(),
                        metered.directCostUsd(), null, metered.gatewayFeeUsd(),
                        SpendReservationStatus.DENIED, request.dataScope().strip(),
                        BUDGET_CAP_EXCEEDED, now, now);
                repository.insert(deniedRow);
                return SpendReservationOutcome.denied(deniedRow, BUDGET_CAP_EXCEEDED);
            }

            AgentSpendReservationRow reservedRow = new AgentSpendReservationRow(
                    UUID.randomUUID(), tenant, request.taskId().strip(), idemKey,
                    request.routeKey().strip(), request.providerKind().strip(),
                    request.tariff().tariffVersion(), request.tariff().currency(),
                    metered.sharedInputTokens(), metered.questionTokens(),
                    metered.inputTokens(), metered.outputTokens(),
                    metered.directCostUsd(), null, metered.gatewayFeeUsd(),
                    SpendReservationStatus.RESERVED, request.dataScope().strip(),
                    null, now, now);
            repository.insert(reservedRow);
            return SpendReservationOutcome.reserved(reservedRow);
        }
    }

    /**
     * Settles a completed provider call using exact tariff metering while keeping input &amp; output token counts.
     */
    @Transactional
    public AgentSpendReservationRow settle(
            String tenantId,
            UUID reservationId,
            long actualSharedInputTokens,
            long actualQuestionTokens,
            long actualOutputTokens,
            BigDecimal actualGatewayFeeUsd,
            AgentSpendTariff tariff) {
        String tenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(tariff, "tariff");

        MeteredCost actual = tariff.meter(
                actualSharedInputTokens, actualQuestionTokens, actualOutputTokens, actualGatewayFeeUsd);
        Instant now = now();
        repository.updateSettlement(
                tenant, reservationId, SpendReservationStatus.SETTLED,
                actual.inputTokens(), actual.outputTokens(),
                actual.directCostUsd(), actual.gatewayFeeUsd(),
                null, now);
        return repository.findById(tenant, reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Spend reservation not found for tenant"));
    }

    /**
     * A7.1: When a provider call times out leaving actual cost unknown, NEVER settle to zero; hold the
     * reserved spend as {@link SpendReservationStatus#UNCERTAIN_HELD} for reconciliation.
     */
    @Transactional
    public AgentSpendReservationRow markUncertainOnTimeout(
            String tenantId,
            UUID reservationId,
            String timeoutReason) {
        String tenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(reservationId, "reservationId");
        AgentSpendReservationRow existing = repository.findById(tenant, reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Spend reservation not found for tenant"));
        String reason = (timeoutReason == null || timeoutReason.isBlank())
                ? PROVIDER_TIMEOUT_HELD
                : timeoutReason.strip();
        Instant now = now();
        repository.updateSettlement(
                tenant, reservationId, SpendReservationStatus.UNCERTAIN_HELD,
                existing.inputTokens(), existing.outputTokens(),
                null, existing.gatewayFeeUsd(), reason, now);
        return repository.findById(tenant, reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Spend reservation not found for tenant"));
    }

    /**
     * A7.2: Records a {@link SpendReservationStatus#DROPPED_SATURATION} audit row when queue depth is
     * saturated so the caller's business operation stays completely intact.
     */
    @Transactional
    public UUID recordSaturationDrop(
            String tenantId,
            String taskId,
            String idempotencyKey,
            String routeKey,
            String providerKind,
            String dataScope,
            String reason) {
        String tenant = requireNonBlank(tenantId, "tenantId");
        String idemKey = requireNonBlank(idempotencyKey, "idempotencyKey");
        Optional<AgentSpendReservationRow> existing = repository.findByIdempotencyKey(tenant, idemKey);
        if (existing.isPresent()) {
            return existing.get().id();
        }
        Instant now = now();
        UUID id = UUID.randomUUID();
        BigDecimal zero = BigDecimal.ZERO.setScale(AgentSpendTariff.COST_SCALE, RoundingMode.HALF_UP);
        AgentSpendReservationRow row = new AgentSpendReservationRow(
                id, tenant, requireNonBlank(taskId, "taskId"), idemKey,
                routeKey == null || routeKey.isBlank() ? "agent-task-queue" : routeKey.strip(),
                providerKind == null || providerKind.isBlank() ? "QUEUE" : providerKind.strip(),
                "none", "USD",
                0L, 0L, 0L, 0L,
                zero, zero, zero,
                SpendReservationStatus.DROPPED_SATURATION,
                dataScope == null || dataScope.isBlank() ? "INTERNAL_SENSITIVE" : dataScope.strip(),
                reason == null || reason.isBlank() ? "QUEUE_DEPTH_SATURATED" : reason.strip(),
                now, now);
        repository.insert(row);
        return id;
    }

    private static void validateRequest(SpendReservationRequest request) {
        Objects.requireNonNull(request, "request");
        requireNonBlank(request.tenantId(), "tenantId");
        requireNonBlank(request.taskId(), "taskId");
        requireNonBlank(request.idempotencyKey(), "idempotencyKey");
        requireNonBlank(request.routeKey(), "routeKey");
        requireNonBlank(request.providerKind(), "providerKind");
        requireNonBlank(request.dataScope(), "dataScope");
        Objects.requireNonNull(request.tariff(), "tariff");
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.strip();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
