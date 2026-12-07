package com.opencrm.order.saga.engine;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled trigger for {@link SagaDeadlineSweeper}, strictly gated by {@code opencrm.saga.enabled=true} (G03).
 */
@Component
@ConditionalOnProperty(prefix = "opencrm.saga", name = "enabled", havingValue = "true")
@Slf4j
public class ScheduledSagaDeadlineSweeper {

    private final SagaDeadlineSweeper sweeper;

    public ScheduledSagaDeadlineSweeper(SagaDeadlineSweeper sweeper) {
        this.sweeper = sweeper;
    }

    @Scheduled(fixedDelayString = "${opencrm.saga.sweeper-interval:PT15S}")
    public void runSweep() {
        int count = sweeper.sweepDueDeadlines().size();
        if (count > 0) {
            log.info("Scheduled saga deadline sweep processed {} due saga(s)", count);
        }
    }
}
