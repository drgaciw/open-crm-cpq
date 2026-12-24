package com.opencrm.quote.lifecycle;

import com.opencrm.quote.client.ApprovalRoutingClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the lifecycle submit BFF when {@link ApprovalRoutingClient} is present; otherwise the
 * fail-closed fallback that refuses every submit.
 */
@Configuration
class LifecycleApprovalRoutingConfiguration {

    @Bean
    @ConditionalOnBean(ApprovalRoutingClient.class)
    BffLifecycleApprovalRouting bffLifecycleApprovalRouting(ApprovalRoutingClient routing, org.springframework.jdbc.core.JdbcTemplate db) {
        return new BffLifecycleApprovalRouting(routing, db);
    }

    @Bean
    @ConditionalOnMissingBean(LifecycleApprovalRouting.class)
    UnavailableLifecycleApprovalRouting unavailableLifecycleApprovalRouting() {
        return new UnavailableLifecycleApprovalRouting();
    }
}
