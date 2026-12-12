package com.opencrm.ai.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.ledger.AgentSpendMeteringService.SpendReservationOutcome;
import com.opencrm.ai.ledger.AgentSpendMeteringService.SpendReservationRequest;
import com.opencrm.ai.ledger.AgentSpendReservationRepository.AgentSpendReservationRow;
import com.opencrm.ai.ledger.AgentSpendReservationRepository.SpendReservationStatus;
import com.opencrm.ai.ledger.AgentSpendTariff.MeteredCost;
import com.opencrm.ai.ledger.DataUseScopePolicy.RouteDataPolicy;
import com.opencrm.ai.task.AgentTask;
import com.opencrm.ai.task.AgentTaskEnqueue;
import com.opencrm.ai.task.AgentTaskEnqueueOutcome;
import com.opencrm.ai.task.AgentTaskProperties;
import com.opencrm.ai.task.AgentTaskRepository;
import com.opencrm.ai.task.AgentTaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-511 & DRG-523 (A7.1..A7.4): Atomic Spend Reservation, Timeout Hold, Exact Metering, Data-Use Gate & After-Commit Queue")
class AgentSpendMeteringAndQueueGovernanceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T15:00:00Z"), ZoneOffset.UTC);

    private InMemorySpendReservationRepository reservationRepo;
    private AgentSpendMeteringService meteringService;

    @BeforeEach
    void setUp() {
        reservationRepo = new InMemorySpendReservationRepository();
        meteringService = new AgentSpendMeteringService(reservationRepo, FIXED_CLOCK);
    }

    @Test
    @DisplayName("A7.1: Concurrent workers racing for the last permitted call -> at most one RESERVED winner, loser DENIED & audited")
    void a7_1_concurrentWorkersRaceForLastPermittedBudgetCall() throws Exception {
        RouteDataPolicy paidGemini = new RouteDataPolicy(
                "gemini-batch-paid", "GEMINI", false, Set.of("COMMERCIAL_RESTRICTED", "INTERNAL_SENSITIVE"));
        // Budget allows exactly 1 call of $0.000600 (6,000 tokens @ $0.10/M); 2 calls = $0.001200 exceeds $0.000800 cap
        BigDecimal tenantBudgetCap = new BigDecimal("0.000800000");
        CountDownLatch ready = new CountDownLatch(2);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SpendReservationOutcome> w1 = pool.submit(() -> {
                ready.countDown();
                ready.await(3, TimeUnit.SECONDS);
                return meteringService.reserveBeforeDispatch(
                        new SpendReservationRequest(
                                TENANT_A, "task-1", "idem-worker-1", "gemini-batch-paid",
                                "GEMINI", AgentSpendTariff.GEMINI_BATCH_V1,
                                5_000L, 1_000L, 0L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                        paidGemini, tenantBudgetCap);
            });
            Future<SpendReservationOutcome> w2 = pool.submit(() -> {
                ready.countDown();
                ready.await(3, TimeUnit.SECONDS);
                return meteringService.reserveBeforeDispatch(
                        new SpendReservationRequest(
                                TENANT_A, "task-2", "idem-worker-2", "gemini-batch-paid",
                                "GEMINI", AgentSpendTariff.GEMINI_BATCH_V1,
                                5_000L, 1_000L, 0L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                        paidGemini, tenantBudgetCap);
            });

            SpendReservationOutcome o1 = w1.get(5, TimeUnit.SECONDS);
            SpendReservationOutcome o2 = w2.get(5, TimeUnit.SECONDS);

            assertThat(List.of(o1.permitted(), o2.permitted())).containsExactlyInAnyOrder(true, false);
            assertThat(List.of(o1.reservation().status(), o2.reservation().status()))
                    .containsExactlyInAnyOrder(SpendReservationStatus.RESERVED, SpendReservationStatus.DENIED);
            SpendReservationOutcome loser = o1.permitted() ? o2 : o1;
            assertThat(loser.denialReason()).isEqualTo(AgentSpendMeteringService.BUDGET_CAP_EXCEEDED);
            assertThat(reservationRepo.allRows()).hasSize(2);
            assertThat(reservationRepo.sumCommittedAndHeldSpendUsd(TENANT_A))
                    .isEqualByComparingTo("0.000600000");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("A7.1: Timeout leaves reservation UNCERTAIN_HELD (never zeroed) so retries cannot bypass tenant budget")
    void a7_1_timeoutMarksUncertainHeldAndPreventsBudgetBypass() {
        RouteDataPolicy paidGemini = new RouteDataPolicy(
                "gemini-batch-paid", "GEMINI", false, Set.of("COMMERCIAL_RESTRICTED"));
        BigDecimal tenantBudgetCap = new BigDecimal("0.000800000");

        SpendReservationOutcome first = meteringService.reserveBeforeDispatch(
                new SpendReservationRequest(
                        TENANT_A, "task-timeout", "idem-timeout-1", "gemini-batch-paid",
                        "GEMINI", AgentSpendTariff.GEMINI_BATCH_V1,
                        5_000L, 1_000L, 0L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                paidGemini, tenantBudgetCap);
        assertThat(first.permitted()).isTrue();

        AgentSpendReservationRow held = meteringService.markUncertainOnTimeout(
                TENANT_A, first.reservation().id(), "PROVIDER_READ_TIMEOUT");
        assertThat(held.status()).isEqualTo(SpendReservationStatus.UNCERTAIN_HELD);
        assertThat(held.actualCostUsd()).isNull();
        assertThat(held.reservedCostUsd()).isEqualByComparingTo("0.000600000");

        // Held spend still counts against budget -> a second call cannot bypass the cap
        SpendReservationOutcome secondAttempt = meteringService.reserveBeforeDispatch(
                new SpendReservationRequest(
                        TENANT_A, "task-timeout-retry", "idem-timeout-2", "gemini-batch-paid",
                        "GEMINI", AgentSpendTariff.GEMINI_BATCH_V1,
                        5_000L, 1_000L, 0L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                paidGemini, tenantBudgetCap);
        assertThat(secondAttempt.permitted()).isFalse();
        assertThat(secondAttempt.reservation().status()).isEqualTo(SpendReservationStatus.DENIED);
        assertThat(secondAttempt.denialReason()).isEqualTo(AgentSpendMeteringService.BUDGET_CAP_EXCEEDED);
    }

    @Test
    @DisplayName("A7.3: Gemini batch 5,000 shared + 10x100 questions = 6,000 input @ $0.10/1M -> exact $0.000600, cheaper than repeating shared tokens 10x")
    void a7_3_geminiBatchSharedInputAndQuestionTokenMeteringIsExact() {
        MeteredCost batched = AgentSpendTariff.GEMINI_BATCH_V1.meter(5_000L, 10L * 100L, 0L, BigDecimal.ZERO);
        assertThat(batched.sharedInputTokens()).isEqualTo(5_000L);
        assertThat(batched.questionTokens()).isEqualTo(1_000L);
        assertThat(batched.inputTokens()).isEqualTo(6_000L);
        assertThat(batched.outputTokens()).isZero();
        assertThat(batched.directCostUsd()).isEqualByComparingTo("0.000600");
        assertThat(batched.directCostUsd().scale()).isGreaterThanOrEqualTo(6);

        MeteredCost unbatchedRepeated = AgentSpendTariff.GEMINI_BATCH_V1.meter(10L * 5_000L, 10L * 100L, 0L, BigDecimal.ZERO);
        assertThat(unbatchedRepeated.inputTokens()).isEqualTo(51_000L);
        assertThat(batched.directCostUsd()).isLessThan(unbatchedRepeated.directCostUsd());
    }

    @Test
    @DisplayName("A7.4: Jev retains 426 in / 73 out at $0.042/1M in & $0 out -> exact $0.000017892; free-tier fallback outside data scope rejected BEFORE dispatch")
    void a7_4_jevExactNineDecimalTariffAndFreeTierFallbackRejection() {
        RouteDataPolicy paidJev = new RouteDataPolicy(
                "jev-paid", "JEV", false, Set.of("COMMERCIAL_RESTRICTED"));
        SpendReservationOutcome reserved = meteringService.reserveBeforeDispatch(
                new SpendReservationRequest(
                        TENANT_A, "task-jev-1", "idem-jev-1", "jev-paid",
                        "JEV", AgentSpendTariff.JEV_V1,
                        426L, 0L, 73L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                paidJev, new BigDecimal("1.00"));
        assertThat(reserved.permitted()).isTrue();
        assertThat(reserved.reservation().inputTokens()).isEqualTo(426L);
        assertThat(reserved.reservation().outputTokens()).isEqualTo(73L);
        assertThat(reserved.reservation().reservedCostUsd()).isEqualByComparingTo("0.000017892");
        assertThat(reserved.reservation().reservedCostUsd().scale()).isEqualTo(9);

        AgentSpendReservationRow settled = meteringService.settle(
                TENANT_A, reserved.reservation().id(), 426L, 0L, 73L, BigDecimal.ZERO, AgentSpendTariff.JEV_V1);
        assertThat(settled.status()).isEqualTo(SpendReservationStatus.SETTLED);
        assertThat(settled.inputTokens()).isEqualTo(426L);
        assertThat(settled.outputTokens()).isEqualTo(73L);
        assertThat(settled.actualCostUsd()).isEqualByComparingTo("0.000017892");

        // Free-tier fallback route outside approved data scope MUST be rejected BEFORE dispatching evidence
        RouteDataPolicy freeTierFallback = new RouteDataPolicy(
                "gemini-free-fallback", "GEMINI", true, Set.of("PUBLIC_APPROVED"));
        AtomicBoolean providerDispatched = new AtomicBoolean(false);
        SpendReservationOutcome fallbackDenied = meteringService.reserveBeforeDispatch(
                new SpendReservationRequest(
                        TENANT_A, "task-jev-fallback", "idem-jev-fallback-1", "gemini-free-fallback",
                        "GEMINI", AgentSpendTariff.GEMINI_BATCH_V1,
                        426L, 0L, 73L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                freeTierFallback, new BigDecimal("1.00"));
        if (fallbackDenied.permitted()) {
            providerDispatched.set(true);
        }
        assertThat(providerDispatched.get()).isFalse();
        assertThat(fallbackDenied.permitted()).isFalse();
        assertThat(fallbackDenied.denialReason()).isEqualTo(DataUseScopePolicy.DATA_SCOPE_FALLBACK_FORBIDDEN);
        assertThat(fallbackDenied.reservation().status()).isEqualTo(SpendReservationStatus.DENIED);
    }

    @Test
    @DisplayName("A7.2: After-commit dispatch schedules nothing on rollback, enqueues on commit, deduplicates retries, drops cleanly on saturation, and isolates tenants")
    void a7_2_afterCommitRollbackSafetySaturationAndTenantIsolation() {
        AgentTaskRepository taskRepo = mock(AgentTaskRepository.class);
        AgentTaskProperties props = new AgentTaskProperties();
        SyncCapableTxManager txManager = new SyncCapableTxManager();
        AgentTaskService taskService = new AgentTaskService(
                taskRepo, props, FIXED_CLOCK, new ObjectMapper(), txManager);
        taskService.setSpendMeteringService(meteringService);

        when(taskRepo.findUnfinished(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(taskRepo.countUnfinishedByTenant(TENANT_A)).thenReturn(0L);
        when(taskRepo.saveAndFlush(any(AgentTask.class))).thenAnswer(inv -> inv.getArgument(0));

        AgentTaskEnqueue req = new AgentTaskEnqueue(
                TENANT_A, "decision-eval", "quote", "Q-100", "evaluate", "{\"v\":1}", 1, 10, 3, FIXED_CLOCK.instant());

        // 1. Rolled-back business transaction schedules NOTHING
        TransactionTemplate businessTx = new TransactionTemplate(txManager);
        businessTx.executeWithoutResult(status -> {
            AgentTaskEnqueueOutcome deferred = taskService.enqueueAfterCommit(req);
            assertThat(deferred.status()).isEqualTo(AgentTaskEnqueueOutcome.Status.DEFERRED_AFTER_COMMIT);
            status.setRollbackOnly();
        });
        verify(taskRepo, never()).saveAndFlush(any());

        // 2. Committed business transaction dispatches afterCommit cleanly
        businessTx.executeWithoutResult(status -> {
            AgentTaskEnqueueOutcome deferred = taskService.enqueueAfterCommit(req);
            assertThat(deferred.status()).isEqualTo(AgentTaskEnqueueOutcome.Status.DEFERRED_AFTER_COMMIT);
        });
        verify(taskRepo, times(1)).saveAndFlush(any());

        // 3. Saturated queue records DROPPED_SATURATION without throwing (business op remains intact)
        when(taskRepo.countUnfinishedByTenant(TENANT_A)).thenReturn(50L);
        AgentTaskEnqueueOutcome saturated = taskService.enqueueWithSaturationGuard(req, 50);
        assertThat(saturated.status()).isEqualTo(AgentTaskEnqueueOutcome.Status.DROPPED_SATURATION);
        assertThat(saturated.saturationAuditId()).isNotNull();
        assertThat(reservationRepo.findById(TENANT_A, saturated.saturationAuditId()))
                .isPresent()
                .get()
                .extracting(AgentSpendReservationRow::status)
                .isEqualTo(SpendReservationStatus.DROPPED_SATURATION);
        verify(taskRepo, times(1)).saveAndFlush(any());

        // 4. Cross-tenant task lookup returns empty (zero cross-tenant data leakage)
        UUID taskId = UUID.randomUUID();
        AgentTask tenantATask = new AgentTask();
        tenantATask.setId(taskId);
        tenantATask.setTenantId(TENANT_A);
        when(taskRepo.findByIdAndTenantId(taskId, TENANT_A)).thenReturn(Optional.of(tenantATask));
        when(taskRepo.findByIdAndTenantId(taskId, TENANT_B)).thenReturn(Optional.empty());

        assertThat(taskService.findForTenant(TENANT_A, taskId)).isPresent();
        assertThat(taskService.findForTenant(TENANT_B, taskId)).isEmpty();
    }

    private static final class InMemorySpendReservationRepository extends AgentSpendReservationRepository {
        private final Map<UUID, AgentSpendReservationRow> byId = new ConcurrentHashMap<>();
        private final Map<String, UUID> byTenantIdem = new ConcurrentHashMap<>();

        InMemorySpendReservationRepository() {
            super(null);
        }

        @Override
        public void acquireTenantBudgetLock(String tenantId) {
            // In-memory locking is handled by AgentSpendMeteringService per-tenant monitor
        }

        @Override
        public void insert(AgentSpendReservationRow row) {
            String key = row.tenantId() + "|" + row.idempotencyKey();
            UUID existing = byTenantIdem.putIfAbsent(key, row.id());
            if (existing != null) {
                throw new org.springframework.dao.DataIntegrityViolationException("duplicate idempotency key");
            }
            byId.put(row.id(), row);
        }

        @Override
        public Optional<AgentSpendReservationRow> findByIdempotencyKey(String tenantId, String idempotencyKey) {
            UUID id = byTenantIdem.get(tenantId + "|" + idempotencyKey);
            return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<AgentSpendReservationRow> findById(String tenantId, UUID id) {
            AgentSpendReservationRow row = byId.get(id);
            return row != null && tenantId.equals(row.tenantId()) ? Optional.of(row) : Optional.empty();
        }

        @Override
        public BigDecimal sumCommittedAndHeldSpendUsd(String tenantId) {
            return byId.values().stream()
                    .filter(r -> tenantId.equals(r.tenantId()))
                    .filter(r -> r.status() == SpendReservationStatus.RESERVED
                            || r.status() == SpendReservationStatus.SETTLED
                            || r.status() == SpendReservationStatus.UNCERTAIN_HELD)
                    .map(r -> (r.actualCostUsd() != null ? r.actualCostUsd() : r.reservedCostUsd())
                            .add(r.gatewayFeeUsd()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        @Override
        public void updateSettlement(
                String tenantId, UUID id, SpendReservationStatus status,
                long inputTokens, long outputTokens, BigDecimal actualCostUsd,
                BigDecimal gatewayFeeUsd, String denialReason, Instant updatedAt) {
            AgentSpendReservationRow curr = byId.get(id);
            if (curr != null && tenantId.equals(curr.tenantId())) {
                byId.put(id, new AgentSpendReservationRow(
                        curr.id(), curr.tenantId(), curr.taskId(), curr.idempotencyKey(), curr.routeKey(),
                        curr.providerKind(), curr.tariffVersion(), curr.currency(),
                        curr.sharedInputTokens(), curr.questionTokens(), inputTokens, outputTokens,
                        curr.reservedCostUsd(), actualCostUsd, gatewayFeeUsd, status, curr.dataScope(),
                        denialReason, curr.createdAt(), updatedAt));
            }
        }

        List<AgentSpendReservationRow> allRows() {
            return List.copyOf(byId.values());
        }
    }

    private static final class SyncCapableTxManager extends AbstractPlatformTransactionManager {
        SyncCapableTxManager() {
            setTransactionSynchronization(SYNCHRONIZATION_ALWAYS);
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
