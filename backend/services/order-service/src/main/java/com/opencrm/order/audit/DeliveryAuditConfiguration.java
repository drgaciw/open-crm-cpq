package com.opencrm.order.audit;

import com.opencrm.audit.AuditTrailService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/** Spring wiring for DRG-468 delivery audit persistence and service (controller remains flag-gated). */
@Configuration
public class DeliveryAuditConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DeliveryAuditRepository deliveryAuditRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcDeliveryAuditRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public DeliveryAuditService deliveryAuditService(
            DeliveryAuditRepository deliveryAuditRepository,
            ObjectProvider<AuditTrailService> auditTrailServiceProvider,
            Clock sagaClock) {
        return new DeliveryAuditService(
                deliveryAuditRepository,
                auditTrailServiceProvider.getIfAvailable(),
                sagaClock
        );
    }
}
