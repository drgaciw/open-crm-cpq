package com.opencrm.ai.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.decision.DecisionController;
import com.opencrm.ai.decision.DecisionEvaluationService;
import com.opencrm.ai.decision.DecisionEvaluatorAdapter;
import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import com.opencrm.ai.decision.DecisionRubricRepository;
import com.opencrm.ai.decision.DecisionRubricService;
import com.opencrm.ai.decision.DecisionScoringEngine;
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
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 55 (W55.1) Loop 3 end-to-end acceptance regression suite for {@code ai-service}
 * exercising {@link AgentTaskService}, {@link AgentSpendMeteringService}, {@link AgentSpendTariff},
 * {@link DataUseScopePolicy}, and {@link DecisionEvaluationService} across A7.1..A7.4 and A3.4.
 */
@Tag("unit")
@DisplayName("Wave 55 Loop 3 Acceptance Suite (ai-service): A7.1..A7.4 Queue/Metering Governance & A3.4 Release Quarantine")
class DecisionServiceA7A3AcceptanceTest {

    private static final String TENANT_A = "tenant-w55-a";
    private static final String TENANT_B = "tenant-w55-b";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T15:15:00Z"), ZoneOffset.UTC);

    private InMemorySpendRepo spendRepo;
    private AgentSpendMeteringService meteringService;

    @BeforeEach
    void setUp() {
        spendRepo = new InMemorySpendRepo();
        meteringService = new AgentSpendMeteringService(spendRepo, CLOCK);
    }

    @Test
    @DisplayName("A7.1: 2-worker race for last permitted call (at most 1 winner) & timeout leaves UNCERTAIN_HELD blocking bypass")
    void a7_1_concurrentBudgetRaceAndTimeoutUncertainHeld() throws Exception {
        RouteDataPolicy paidRoute = new RouteDataPolicy(
                "gemini-paid", "GEMINI", false, Set.of("COMMERCIAL_RESTRICTED"));
        BigDecimal cap = new BigDecimal("0.000700000");

        CountDownLatch gate = new CountDownLatch(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SpendReservationOutcome> f1 = pool.submit(() -> {
                gate.countDown();
                gate.await(3, TimeUnit.SECONDS);
                return meteringService.reserveBeforeDispatch(
                        new SpendReservationRequest(
                                TENANT_A, "t-1", "race-1", "gemini-paid", "GEMINI",
                                AgentSpendTariff.GEMINI_BATCH_V1, 5_000L, 1_000L, 0L,
                                BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                        paidRoute, cap);
            });
            Future<SpendReservationOutcome> f2 = pool.submit(() -> {
                gate.countDown();
                gate.await(3, TimeUnit.SECONDS);
                return meteringService.reserveBeforeDispatch(
                        new SpendReservationRequest(
                                TENANT_A, "t-2", "race-2", "gemini-paid", "GEMINI",
                                AgentSpendTariff.GEMINI_BATCH_V1, 5_000L, 1_000L, 0L,
                                BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                        paidRoute, cap);
            });

            SpendReservationOutcome o1 = f1.get(5, TimeUnit.SECONDS);
            SpendReservationOutcome o2 = f2.get(5, TimeUnit.SECONDS);
            assertThat(List.of(o1.permitted(), o2.permitted())).containsExactlyInAnyOrder(true, false);

            SpendReservationOutcome winner = o1.permitted() ? o1 : o2;
            SpendReservationOutcome loser = o1.permitted() ? o2 : o1;
            assertThat(winner.reservation().status()).isEqualTo(SpendReservationStatus.RESERVED);
            assertThat(loser.reservation().status()).isEqualTo(SpendReservationStatus.DENIED);
            assertThat(loser.denialReason()).isEqualTo(AgentSpendMeteringService.BUDGET_CAP_EXCEEDED);

            // Provider timeout -> UNCERTAIN_HELD (never zeroed, stays counted against tenant cap)
            AgentSpendReservationRow held = meteringService.markUncertainOnTimeout(
                    TENANT_A, winner.reservation().id(), "PROVIDER_TIMEOUT");
            assertThat(held.status()).isEqualTo(SpendReservationStatus.UNCERTAIN_HELD);
            assertThat(held.actualCostUsd()).isNull();
            assertThat(held.reservedCostUsd()).isEqualByComparingTo("0.000600000");

            SpendReservationOutcome retryAttempt = meteringService.reserveBeforeDispatch(
                    new SpendReservationRequest(
                            TENANT_A, "t-retry", "race-3", "gemini-paid", "GEMINI",
                            AgentSpendTariff.GEMINI_BATCH_V1, 5_000L, 1_000L, 0L,
                            BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                    paidRoute, cap);
            assertThat(retryAttempt.permitted()).isFalse();
            assertThat(retryAttempt.reservation().status()).isEqualTo(SpendReservationStatus.DENIED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("A7.2: Rolled-back tx schedules nothing, saturation records DROPPED_SATURATION preserving business op, cross-tenant lookup empty")
    void a7_2_rollbackSafetySaturationDropAndCrossTenantIsolation() {
        AgentTaskRepository taskRepo = mock(AgentTaskRepository.class);
        AgentTaskProperties props = new AgentTaskProperties();
        SyncTxManager txManager = new SyncTxManager();
        AgentTaskService taskService = new AgentTaskService(taskRepo, props, CLOCK, new ObjectMapper(), txManager);
        taskService.setSpendMeteringService(meteringService);

        when(taskRepo.findUnfinished(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(taskRepo.countUnfinishedByTenant(TENANT_A)).thenReturn(0L);
        when(taskRepo.saveAndFlush(any(AgentTask.class))).thenAnswer(inv -> inv.getArgument(0));

        AgentTaskEnqueue enqueueReq = new AgentTaskEnqueue(
                TENANT_A, "decision-eval", "quote", "Q-55", "advise", "{\"q\":55}", 1, 5, 3, CLOCK.instant());

        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> {
            assertThat(taskService.enqueueAfterCommit(enqueueReq).status())
                    .isEqualTo(AgentTaskEnqueueOutcome.Status.DEFERRED_AFTER_COMMIT);
            status.setRollbackOnly();
        });
        verify(taskRepo, never()).saveAndFlush(any());

        tx.executeWithoutResult(_ -> taskService.enqueueAfterCommit(enqueueReq));
        verify(taskRepo, times(1)).saveAndFlush(any());

        // Saturated queue records DROPPED_SATURATION without throwing
        when(taskRepo.countUnfinishedByTenant(TENANT_A)).thenReturn(25L);
        AgentTaskEnqueueOutcome saturated = taskService.enqueueWithSaturationGuard(enqueueReq, 25);
        assertThat(saturated.status()).isEqualTo(AgentTaskEnqueueOutcome.Status.DROPPED_SATURATION);
        assertThat(spendRepo.findById(TENANT_A, saturated.saturationAuditId()))
                .isPresent()
                .get()
                .extracting(agentSpendReservationRow -> agentSpendReservationRow.status())
                .isEqualTo(SpendReservationStatus.DROPPED_SATURATION);

        // Cross-tenant task lookup returns empty
        UUID id = UUID.randomUUID();
        AgentTask owned = new AgentTask();
        owned.setId(id);
        owned.setTenantId(TENANT_A);
        when(taskRepo.findByIdAndTenantId(id, TENANT_A)).thenReturn(Optional.of(owned));
        when(taskRepo.findByIdAndTenantId(id, TENANT_B)).thenReturn(Optional.empty());
        assertThat(taskService.findForTenant(TENANT_A, id)).isPresent();
        assertThat(taskService.findForTenant(TENANT_B, id)).isEmpty();
    }

    @Test
    @DisplayName("A7.3 & A7.4: Gemini 6,000-token $0.000600, Jev 426/73 $0.000017892, and free-tier fallback rejected before dispatch")
    void a7_3AndA7_4ExactTariffMeteringAndFreeTierFallbackRejection() {
        // A7.3: Gemini batch 5,000 shared + 10x100 questions = 6,000 input @ $0.10/1M -> $0.000600 (0 output)
        MeteredCost gemini = AgentSpendTariff.GEMINI_BATCH_V1.meter(5_000L, 1_000L, 0L, BigDecimal.ZERO);
        assertThat(gemini.inputTokens()).isEqualTo(6_000L);
        assertThat(gemini.outputTokens()).isZero();
        assertThat(gemini.directCostUsd()).isEqualByComparingTo("0.000600");

        // A7.4: Jev 426 input / 73 output @ $0.042/1M -> $0.000017892 before gateway fees
        MeteredCost jev = AgentSpendTariff.JEV_V1.meter(426L, 0L, 73L, BigDecimal.ZERO);
        assertThat(jev.inputTokens()).isEqualTo(426L);
        assertThat(jev.outputTokens()).isEqualTo(73L);
        assertThat(jev.directCostUsd()).isEqualByComparingTo("0.000017892");
        assertThat(jev.directCostUsd().scale()).isEqualTo(9);

        // Free-tier fallback outside approved data scope rejected BEFORE sending any evidence
        RouteDataPolicy freeTierFallback = new RouteDataPolicy(
                "gemini-free", "GEMINI", true, Set.of("PUBLIC_APPROVED"));
        AtomicBoolean dispatched = new AtomicBoolean(false);
        SpendReservationOutcome denied = meteringService.reserveBeforeDispatch(
                new SpendReservationRequest(
                        TENANT_A, "t-jev-fb", "idem-fb-1", "gemini-free", "GEMINI",
                        AgentSpendTariff.GEMINI_BATCH_V1, 426L, 0L, 73L, BigDecimal.ZERO, "COMMERCIAL_RESTRICTED"),
                freeTierFallback, new BigDecimal("1.00"));
        if (denied.permitted()) {
            dispatched.set(true);
        }
        assertThat(dispatched.get()).isFalse();
        assertThat(denied.permitted()).isFalse();
        assertThat(denied.denialReason()).isEqualTo(DataUseScopePolicy.DATA_SCOPE_FALLBACK_FORBIDDEN);
        assertThat(denied.reservation().status()).isEqualTo(SpendReservationStatus.DENIED);
    }

    @Test
    @DisplayName("A3.4: Release mismatch quarantined, cache invalidated, requalification flagged, and opencrm.jev.decision-service.enabled=false preserved")
    void a3_4_releaseDriftQuarantineCacheInvalidationAndDefaultDisabledFlagPreserved() throws Exception {
        // Verify opencrm.jev.decision-service.enabled default stays false
        Constructor<?> ctor = DecisionController.class.getConstructors()[0];
        Parameter flagParam = ctor.getParameters()[2];
        assertThat(flagParam.getAnnotation(Value.class).value())
                .isEqualTo("${opencrm.jev.decision-service.enabled:false}");

        DecisionRubricRepository repo = mock(DecisionRubricRepository.class);
        RubricVersionRecord rubric = new RubricVersionRecord(
                UUID.randomUUID(), TENANT_A, "deal-priority", 1, RubricStatus.ACTIVE,
                "author-1", "approver-2", "a".repeat(64),
                new RubricDefinition("deal-priority", "Deal Priority",
                        List.of(new RubricQuestion("c1", QuestionKind.SCORE, "Score", BigDecimal.ONE, true,
                                List.of(new RubricLevel("L0", "Low"), new RubricLevel("L1", "High")),
                                null, List.of())),
                        List.of(), Set.of()),
                new CapabilityProfile(
                        Set.of(ProviderKind.JEV),
                        Map.of(ProviderKind.JEV, "typesafe/jev"),
                        10, 4000,
                        Map.of(ProviderKind.JEV, "jev-2026.11")),
                null, CLOCK.instant(), CLOCK.instant(), CLOCK.instant(), null);
        when(repo.findById(TENANT_A, rubric.id())).thenReturn(Optional.of(rubric));
        when(repo.findById(TENANT_B, rubric.id())).thenReturn(Optional.empty());

        AtomicReference<String> release = new AtomicReference<>("jev-2026.11");
        DecisionEvaluatorAdapter adapter = new DecisionEvaluatorAdapter() {
            @Override
            public ProviderKind provider() {
                return ProviderKind.JEV;
            }

            @Override
            public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(
                        ProviderKind.JEV, "typesafe/jev", "resp-w55", new BigDecimal("0.000017892"),
                        List.of(), List.of(),
                        List.of(new ScoreResponse("c1", List.of("L0", "L1"),
                                List.of(BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, "typesafe/jev", "resp-w55",
                                new BigDecimal("0.000017892"))),
                        release.get(), true);
            }
        };

        DecisionEvaluationService evalService = new DecisionEvaluationService(
                repo, new DecisionScoringEngine(), List.of(adapter));

        // Approved release -> EVALUATED & cached
        DecisionEvaluationResult ok = evalService.evaluate(TENANT_A, new DecisionEvaluationRequest(
                rubric.id(), "deal-w55", "corr-1", List.of(), List.of()));
        assertThat(ok.status()).isEqualTo(EvaluationStatus.EVALUATED);
        assertThat(ok.cacheReusable()).isTrue();
        assertThat(evalService.getCachedReusableResult(TENANT_A, rubric.id(), "deal-w55")).isPresent();

        // Release drifted -> quarantined, cache invalidated, requalification flagged
        release.set("jev-2026.12-drifted");
        DecisionEvaluationResult quarantined = evalService.evaluate(TENANT_A, new DecisionEvaluationRequest(
                rubric.id(), "deal-w55", "corr-2", List.of(), List.of()));
        assertThat(quarantined.releaseQuarantined()).isTrue();
        assertThat(quarantined.quarantineReason()).isEqualTo(DecisionEvaluationService.RELEASE_IDENTITY_MISMATCH);
        assertThat(quarantined.requalificationRequired()).isTrue();
        assertThat(quarantined.cacheReusable()).isFalse();
        assertThat(evalService.getCachedReusableResult(TENANT_A, rubric.id(), "deal-w55")).isEmpty();

        // Cross-tenant evaluation fails closed with 404
        assertThatThrownBy(() -> evalService.evaluate(TENANT_B, new DecisionEvaluationRequest(
                rubric.id(), "deal-w55", "corr-foreign", List.of(), List.of())))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(new DecisionController(mock(DecisionRubricService.class), evalService, false)).isNotNull();
    }

    private static final class InMemorySpendRepo extends AgentSpendReservationRepository {
        private final Map<UUID, AgentSpendReservationRow> byId = new ConcurrentHashMap<>();
        private final Map<String, UUID> byIdem = new ConcurrentHashMap<>();

        InMemorySpendRepo() {
            super(null);
        }

        @Override
        public void acquireTenantBudgetLock(String tenantId) {
        }

        @Override
        public void insert(AgentSpendReservationRow row) {
            if (byIdem.putIfAbsent(row.tenantId() + "|" + row.idempotencyKey(), row.id()) != null) {
                throw new DataIntegrityViolationException("duplicate idempotency key");
            }
            byId.put(row.id(), row);
        }

        @Override
        public Optional<AgentSpendReservationRow> findByIdempotencyKey(String tenantId, String idempotencyKey) {
            UUID id = byIdem.get(tenantId + "|" + idempotencyKey);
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
                    .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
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
    }

    private static final class SyncTxManager extends AbstractPlatformTransactionManager {
        @java.io.Serial
        private static final long serialVersionUID = 3577277238112418395L;

        SyncTxManager() {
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
