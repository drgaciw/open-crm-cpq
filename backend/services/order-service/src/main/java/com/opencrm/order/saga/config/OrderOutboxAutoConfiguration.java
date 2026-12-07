package com.opencrm.order.saga.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventActorResolver;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.service.CancelOrderCommandHandler;
import com.opencrm.order.service.SubmitOrderCommandHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

/**
 * Auto-configuration for {@code order-service}'s transactional outbox publisher and {@code SubmitOrder}/{@code CancelOrder}
 * handlers (DRG-464 / BC-08-01).
 *
 * <p>Registered in {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports} so
 * {@code @ConditionalOnBean(OutboxEventRepository.class)} evaluates AFTER {@code @EnableJpaRepositories} registers
 * {@link OutboxEventRepository} (mirroring {@code OutboxRelayAutoConfiguration} in {@code libs/common}).
 */
@AutoConfiguration(afterName = "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration")
@ConditionalOnBean(OutboxEventRepository.class)
public class OrderOutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxEventPublisher outboxEventPublisher(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            ObjectProvider<EventActorResolver> actorResolver) {
        return new OutboxEventPublisher(outboxEventRepository, objectMapper, actorResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public OrderEventPublisher orderEventPublisher(OutboxEventPublisher outboxEventPublisher) {
        return new OrderEventPublisher(outboxEventPublisher);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubmitOrderCommandHandler submitOrderCommandHandler(
            OrderRepository orderRepository,
            SagaInboxClaimer sagaInboxClaimer,
            OrderEventPublisher orderEventPublisher,
            Clock sagaClock) {
        return new SubmitOrderCommandHandler(orderRepository, sagaInboxClaimer, orderEventPublisher, sagaClock);
    }

    @Bean
    @ConditionalOnMissingBean
    public CancelOrderCommandHandler cancelOrderCommandHandler(
            OrderRepository orderRepository,
            SagaInboxClaimer sagaInboxClaimer,
            OrderEventPublisher orderEventPublisher,
            Clock sagaClock) {
        return new CancelOrderCommandHandler(orderRepository, sagaInboxClaimer, orderEventPublisher, sagaClock);
    }
}
