package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.order.audit.DeliveryAuditConfiguration;
import com.opencrm.order.audit.DeliveryAuditController;
import com.opencrm.order.event.OrderCommandKafkaListener;
import com.opencrm.order.licence.LicenceDeterminationConfiguration;
import com.opencrm.order.licence.LicenceDeterminationController;
import com.opencrm.order.saga.config.OrderOutboxAutoConfiguration;
import com.opencrm.order.saga.config.SagaConfiguration;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.OrderReplySagaListener;
import com.opencrm.order.saga.engine.QuoteAcceptedSagaListener;
import com.opencrm.order.saga.engine.ScheduledSagaDeadlineSweeper;
import com.opencrm.order.saga.observability.SagaObservabilityController;
import com.opencrm.order.saga.observability.SagaObservabilityService;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.port.LoggingSagaCommandPort;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.port.SagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies G03 feature-flag gating: {@code QuoteAcceptedSagaListener}, {@code OrderCommandKafkaListener},
 * {@code OrderReplySagaListener}, and {@code ScheduledSagaDeadlineSweeper} are absent when
 * {@code opencrm.saga.enabled} is false/unset and registered only when {@code opencrm.saga.enabled=true},
 * and {@code OutboxSagaCommandPort} activates when {@code OutboxEventRepository} is present while
 * {@code LoggingSagaCommandPort} stays as the non-JPA fallback.
 */
@DisplayName("DRG-505 / DRG-464 G03: opencrm.saga.enabled gates all Kafka listeners and scheduled sweeper")
class SagaFeatureFlagGatingTest {

    private final ApplicationContextRunner jpaBackedRunner = new ApplicationContextRunner()
            .withBean(JdbcTemplate.class, () -> Mockito.mock(JdbcTemplate.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(OutboxEventRepository.class, () -> Mockito.mock(OutboxEventRepository.class))
            .withBean(SagaRepository.class, InMemorySagaRepository::new)
            .withBean(SagaInboxClaimer.class, () -> (ns, key) -> true)
            .withBean(AuditTrailService.class, () -> Mockito.mock(AuditTrailService.class))
            .withConfiguration(AutoConfigurations.of(OrderOutboxAutoConfiguration.class))
            .withUserConfiguration(
                    SagaConfiguration.class,
                    QuoteAcceptedSagaListener.class,
                    OrderCommandKafkaListener.class,
                    OrderReplySagaListener.class,
                    ScheduledSagaDeadlineSweeper.class,
                    SagaObservabilityService.class,
                    SagaObservabilityController.class,
                    DeliveryAuditConfiguration.class,
                    DeliveryAuditController.class,
                    LicenceDeterminationConfiguration.class,
                    LicenceDeterminationController.class
            );

    private final ApplicationContextRunner nonJpaRunner = new ApplicationContextRunner()
            .withBean(JdbcTemplate.class, () -> Mockito.mock(JdbcTemplate.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SagaRepository.class, InMemorySagaRepository::new)
            .withBean(SagaInboxClaimer.class, () -> (ns, key) -> true)
            .withConfiguration(AutoConfigurations.of(OrderOutboxAutoConfiguration.class))
            .withUserConfiguration(
                    SagaConfiguration.class,
                    QuoteAcceptedSagaListener.class,
                    ScheduledSagaDeadlineSweeper.class
            );

    @Test
    @DisplayName("when opencrm.saga.enabled is unset (default false), all listeners and scheduled sweeper are NOT registered")
    void disabledByDefault() {
        jpaBackedRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SagaProperties.class).isEnabled()).isFalse();
            assertThat(context).doesNotHaveBean(QuoteAcceptedSagaListener.class);
            assertThat(context).doesNotHaveBean(OrderCommandKafkaListener.class);
            assertThat(context).doesNotHaveBean(OrderReplySagaListener.class);
            assertThat(context).doesNotHaveBean(ScheduledSagaDeadlineSweeper.class);
            assertThat(context).doesNotHaveBean(SagaObservabilityController.class);
            assertThat(context).doesNotHaveBean(DeliveryAuditController.class);
            assertThat(context).doesNotHaveBean(LicenceDeterminationController.class);
            assertThat(context.getBean(SagaCommandPort.class)).isInstanceOf(OutboxSagaCommandPort.class);
        });
    }

    @Test
    @DisplayName("when opencrm.saga.enabled=true, all Kafka listeners and scheduled sweeper ARE registered")
    void enabledWhenFlagIsTrue() {
        jpaBackedRunner.withPropertyValues("opencrm.saga.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SagaProperties.class).isEnabled()).isTrue();
                    assertThat(context).hasSingleBean(QuoteAcceptedSagaListener.class);
                    assertThat(context).hasSingleBean(OrderCommandKafkaListener.class);
                    assertThat(context).hasSingleBean(OrderReplySagaListener.class);
                    assertThat(context).hasSingleBean(ScheduledSagaDeadlineSweeper.class);
                    assertThat(context).hasSingleBean(SagaObservabilityController.class);
                    assertThat(context).hasSingleBean(DeliveryAuditController.class);
                    assertThat(context).hasSingleBean(LicenceDeterminationController.class);
                    assertThat(context.getBean(SagaCommandPort.class)).isInstanceOf(OutboxSagaCommandPort.class);
                });
    }

    @Test
    @DisplayName("without OutboxEventRepository, LoggingSagaCommandPort stays as the fallback bean")
    void loggingFallbackWithoutOutboxRepository() {
        nonJpaRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SagaCommandPort.class)).isInstanceOf(LoggingSagaCommandPort.class);
        });
    }
}
