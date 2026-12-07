package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.order.saga.config.SagaConfiguration;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteAcceptedSagaListener;
import com.opencrm.order.saga.engine.ScheduledSagaDeadlineSweeper;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies G03 feature-flag gating: {@code QuoteAcceptedSagaListener} and {@code ScheduledSagaDeadlineSweeper}
 * are absent when {@code opencrm.saga.enabled} is false/unset and registered only when {@code opencrm.saga.enabled=true}.
 */
@DisplayName("DRG-505 G03: opencrm.saga.enabled gates Kafka listener and scheduled sweeper")
class SagaFeatureFlagGatingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(JdbcTemplate.class, () -> Mockito.mock(JdbcTemplate.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SagaRepository.class, InMemorySagaRepository::new)
            .withBean(SagaInboxClaimer.class, () -> (ns, key) -> true)
            .withUserConfiguration(
                    SagaConfiguration.class,
                    QuoteAcceptedSagaListener.class,
                    ScheduledSagaDeadlineSweeper.class
            );

    @Test
    @DisplayName("when opencrm.saga.enabled is unset (default false), listener and scheduled sweeper are NOT registered")
    void disabledByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SagaProperties.class).isEnabled()).isFalse();
            assertThat(context).doesNotHaveBean(QuoteAcceptedSagaListener.class);
            assertThat(context).doesNotHaveBean(ScheduledSagaDeadlineSweeper.class);
        });
    }

    @Test
    @DisplayName("when opencrm.saga.enabled=true, listener and scheduled sweeper ARE registered")
    void enabledWhenFlagIsTrue() {
        runner.withPropertyValues("opencrm.saga.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SagaProperties.class).isEnabled()).isTrue();
                    assertThat(context).hasSingleBean(QuoteAcceptedSagaListener.class);
                    assertThat(context).hasSingleBean(ScheduledSagaDeadlineSweeper.class);
                });
    }
}
