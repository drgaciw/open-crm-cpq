package com.opencrm.order.fulfillment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Spring wiring for the per-line fulfillment orchestrator (DRG-466 / BC-08-03).
 *
 * <p>Declares zero HTTP controllers and zero outbound HTTP clients, preserving the controller-free
 * order-service scaffold invariant.
 */
@Configuration
public class FulfillmentConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public FulfillmentStepPort fulfillmentStepPort() {
        return new LoggingFulfillmentStepPort();
    }

    @Bean
    @ConditionalOnMissingBean
    public FulfillmentRepository fulfillmentRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcFulfillmentRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public FulfillmentOrchestratorService fulfillmentOrchestratorService(
            FulfillmentRepository fulfillmentRepository,
            FulfillmentStepPort fulfillmentStepPort,
            Clock sagaClock) {
        return new FulfillmentOrchestratorService(fulfillmentRepository, fulfillmentStepPort, sagaClock);
    }
}
