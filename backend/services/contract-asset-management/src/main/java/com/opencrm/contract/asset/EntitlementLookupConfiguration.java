package com.opencrm.contract.asset;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link EmptyEntitlementLookup} as the default {@link EntitlementLookup} bean only when no real
 * entitlement ledger implementation (e.g. DRG-460) is present in the Spring context (DRG-700).
 */
@Configuration(proxyBeanMethods = false)
public class EntitlementLookupConfiguration {

    @Bean
    @ConditionalOnMissingBean(EntitlementLookup.class)
    public EntitlementLookup emptyEntitlementLookup() {
        return new EmptyEntitlementLookup();
    }
}
