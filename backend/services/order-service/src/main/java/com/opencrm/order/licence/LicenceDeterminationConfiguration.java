package com.opencrm.order.licence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Spring wiring for DRG-495 licence determination repository and service.
 * The REST controller remains strictly gated by {@code opencrm.saga.enabled=true}.
 */
@Configuration
public class LicenceDeterminationConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LicenceDeterminationRepository licenceDeterminationRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcLicenceDeterminationRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public LicenseDeterminationService licenseDeterminationService(
            LicenceDeterminationRepository repository,
            ObjectProvider<QuoteToRevenueSagaEngine> sagaEngineProvider,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<AuditTrailService> auditTrailServiceProvider,
            Clock sagaClock) {
        return new LicenseDeterminationService(
                repository,
                sagaEngineProvider.getIfAvailable(),
                eventPublisher,
                auditTrailServiceProvider.getIfAvailable(),
                sagaClock
        );
    }
}
