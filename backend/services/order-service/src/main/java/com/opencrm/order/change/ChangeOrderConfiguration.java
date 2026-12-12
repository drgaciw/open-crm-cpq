package com.opencrm.order.change;

import com.opencrm.order.audit.DeliveryAuditService;
import com.opencrm.order.fulfillment.FulfillmentOrchestratorService;
import com.opencrm.order.fulfillment.FulfillmentRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/** Spring wiring for DRG-467 PNR-gated change orders and in-flight revisions. */
@Configuration
public class ChangeOrderConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ChangeOrderRepository changeOrderRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcChangeOrderRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public ChangeOrderService changeOrderService(
            ChangeOrderRepository changeOrderRepository,
            FulfillmentRepository fulfillmentRepository,
            FulfillmentOrchestratorService fulfillmentOrchestratorService,
            DeliveryAuditService deliveryAuditService,
            Clock sagaClock) {
        return new ChangeOrderService(
                changeOrderRepository,
                fulfillmentRepository,
                fulfillmentOrchestratorService,
                deliveryAuditService,
                sagaClock
        );
    }
}
