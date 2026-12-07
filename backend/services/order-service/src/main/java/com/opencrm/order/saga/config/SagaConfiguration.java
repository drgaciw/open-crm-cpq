package com.opencrm.order.saga.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.engine.SagaDeadlineSweeper;
import com.opencrm.order.saga.persistence.JdbcSagaRepository;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.port.ContractRequirementPolicy;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.port.LoggingSagaCommandPort;
import com.opencrm.order.saga.port.SagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Spring wiring for the Quote-to-Revenue persisted process manager (DRG-505).
 *
 * <p>Core engine and persistence beans are wired here; active Kafka ingestion ({@code QuoteAcceptedSagaListener})
 * and scheduled sweeping ({@code ScheduledSagaDeadlineSweeper}) remain gated by {@code opencrm.saga.enabled=true}.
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
    @ConditionalOnMissingBean
    public SagaCommandPort sagaCommandPort() {
        return new LoggingSagaCommandPort();
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaRepository sagaRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        return new JdbcSagaRepository(jdbcTemplate, objectMapper);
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
            Clock sagaClock
    ) {
        return new QuoteToRevenueSagaEngine(
                sagaRepository,
                sagaInboxClaimer,
                sagaCommandPort,
                contractRequirementPolicy,
                sagaProperties,
                objectMapper,
                sagaClock
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaDeadlineSweeper sagaDeadlineSweeper(
            SagaRepository sagaRepository,
            QuoteToRevenueSagaEngine quoteToRevenueSagaEngine,
            SagaProperties sagaProperties,
            Clock sagaClock
    ) {
        return new SagaDeadlineSweeper(sagaRepository, quoteToRevenueSagaEngine, sagaProperties, sagaClock);
    }
}
