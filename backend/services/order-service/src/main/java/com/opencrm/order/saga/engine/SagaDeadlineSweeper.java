package com.opencrm.order.saga.engine;

import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.persistence.SagaRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Sweeps due active sagas using PostgreSQL {@code FOR UPDATE SKIP LOCKED} leasing and a controllable {@link Clock}
 * (ADR-025 D-04/D-05, ADR-027 D-01/D-04/D-06).
 */
@Slf4j
public class SagaDeadlineSweeper {

    private final SagaRepository repository;
    private final QuoteToRevenueSagaEngine engine;
    private final SagaProperties properties;
    private final Clock clock;

    public SagaDeadlineSweeper(
            SagaRepository repository,
            QuoteToRevenueSagaEngine engine,
            SagaProperties properties,
            Clock clock
    ) {
        this.repository = repository;
        this.engine = engine;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Leases up to {@link SagaProperties#getSweeperBatchSize()} active sagas whose scheduled retry backoff
     * ({@code retry_ready_at}) has elapsed and dispatches their deferred retry commands (DRG-1018).
     *
     * @return updated snapshots of the sagas whose retries were dispatched
     */
    @Transactional
    public List<SagaInstance> sweepDueRetries() {
        Instant now = clock.instant();
        List<SagaInstance> dueRetries = repository.leaseDueRetriesForSweep(now, properties.getSweeperBatchSize());
        if (dueRetries.isEmpty()) {
            return List.of();
        }
        List<SagaInstance> processed = new ArrayList<>(dueRetries.size());
        for (SagaInstance saga : dueRetries) {
            SagaInstance updated = engine.dispatchDueRetry(saga);
            processed.add(updated);
            log.info("Dispatched due retry sagaId={} quoteId={} state={} step={} attempt={} compStep={} compAttempt={}",
                    updated.id(), updated.quoteId(), updated.state(), updated.currentStep(),
                    updated.currentAttempt(), updated.compensationStep(), updated.compensationAttempt());
        }
        return List.copyOf(processed);
    }

    /**
     * Dispatches any due retries whose backoff has expired, then leases up to
     * {@link SagaProperties#getSweeperBatchSize()} due sagas with {@code FOR UPDATE SKIP LOCKED}
     * and applies ADR-027 timeout handling (retry, reverse compensation, or parking).
     *
     * @return updated snapshots of the swept sagas
     */
    @Transactional
    public List<SagaInstance> sweepDueDeadlines() {
        Instant now = clock.instant();
        List<SagaInstance> processed = new ArrayList<>();
        List<SagaInstance> dueRetries = repository.leaseDueRetriesForSweep(now, properties.getSweeperBatchSize());
        for (SagaInstance saga : dueRetries) {
            SagaInstance updated = engine.dispatchDueRetry(saga);
            processed.add(updated);
            log.info("Dispatched due retry sagaId={} quoteId={} state={} step={} attempt={} compStep={} compAttempt={}",
                    updated.id(), updated.quoteId(), updated.state(), updated.currentStep(),
                    updated.currentAttempt(), updated.compensationStep(), updated.compensationAttempt());
        }
        List<SagaInstance> dueSagas = repository.leaseDueSagasForSweep(now, properties.getSweeperBatchSize());
        for (SagaInstance saga : dueSagas) {
            SagaInstance updated = engine.handleTimeout(saga);
            processed.add(updated);
            log.info("Swept due sagaId={} quoteId={} newState={} step={} compStep={}",
                    updated.id(), updated.quoteId(), updated.state(), updated.currentStep(), updated.compensationStep());
        }
        return List.copyOf(processed);
    }
}
