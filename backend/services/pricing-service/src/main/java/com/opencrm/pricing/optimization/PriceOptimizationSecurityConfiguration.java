package com.opencrm.pricing.optimization;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Advice is derived from Finance cost: a floor price and its floor margin give the unit cost back. Cost is
 * {@code Admin} only ({@code CostBasisSecurityConfiguration}: not shown to sellers), so this is too. Opening it to
 * sellers or approval tiers is an access decision for the owner. In {@code dev} mode the chain permits everything.
 */
@Configuration(proxyBeanMethods = false)
class PriceOptimizationSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer priceOptimizationAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers(PriceOptimizationController.PATH + "/**")
                .hasAuthority(authority);
    }
}
