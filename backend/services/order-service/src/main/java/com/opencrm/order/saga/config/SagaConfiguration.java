package com.opencrm.order.saga.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.order.persistence.JdbcOrderRepository;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.engine.SagaDeadlineSweeper;
import com.opencrm.order.saga.persistence.JdbcSagaRepository;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.port.ContractRequirementPolicy;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.port.LoggingSagaCommandPort;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.port.SagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Spring wiring for the Quote-to-Revenue persisted process manager (DRG-505) and order persistence/command port
 * (DRG-464 / BC-08-01).
 *
 * <p>Wires {@link OutboxSagaCommandPort} whenever {@link OutboxEventPublisher} is available (auto-configured by
 * {@link OrderOutboxAutoConfiguration} when JPA {@code OutboxEventRepository} is present), falling back to
 * {@link LoggingSagaCommandPort} for non-JPA context tests. Active Kafka listeners and scheduled sweeping remain
 * gated by {@code opencrm.saga.enabled=true}.
 */
@Configuration
@EnableConfigurationProperties(SagaProperties.class)
public class SagaConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public Clock sagaClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public KafkaInbox fallbackKafkaInbox(JdbcTemplate jdbcTemplate) {
        return new KafkaInbox(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaInboxClaimer sagaInboxClaimer(KafkaInbox kafkaInbox) {
        return kafkaInbox::claimKey;
    }

    @Bean
    @ConditionalOnMissingBean
    public ContractRequirementPolicy contractRequirementPolicy() {
        return new DefaultContractRequirementPolicy();
    }

    @Bean
    @ConditionalOnMissingBean(SagaCommandPort.class)
    public SagaCommandPort sagaCommandPort(
            ObjectProvider<OutboxEventPublisher> outboxEventPublisherProvider,
            ObjectMapper objectMapper) {
        OutboxEventPublisher publisher = outboxEventPublisherProvider.getIfAvailable();
        if (publisher != null) {
            return new OutboxSagaCommandPort(publisher, objectMapper);
        }
        return new LoggingSagaCommandPort();
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaRepository sagaRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        return new JdbcSagaRepository(jdbcTemplate, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public OrderRepository orderRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcOrderRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public QuoteToRevenueSagaEngine quoteToRevenueSagaEngine(
            SagaRepository sagaRepository,
            SagaInboxClaimer sagaInboxClaimer,
            SagaCommandPort sagaCommandPort,
            ContractRequirementPolicy contractRequirementPolicy,
            SagaProperties sagaProperties,
            ObjectMapper objectMapper,
            Clock sagaClock) {
        return new QuoteToRevenueSagaEngine(
                sagaRepository,
                sagaInboxClaimer,
                sagaCommandPort,
                contractRequirementPolicy,
                sagaProperties,
                objectMapper,
                sagaClock);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaDeadlineSweeper sagaDeadlineSweeper(
            SagaRepository sagaRepository,
            QuoteToRevenueSagaEngine quoteToRevenueSagaEngine,
            SagaProperties sagaProperties,
            Clock sagaClock) {
        return new SagaDeadlineSweeper(sagaRepository, quoteToRevenueSagaEngine, sagaProperties, sagaClock);
    }
}
