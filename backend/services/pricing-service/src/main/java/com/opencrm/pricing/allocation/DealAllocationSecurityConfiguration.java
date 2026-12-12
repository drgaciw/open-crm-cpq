package com.opencrm.pricing.allocation;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DealAllocationSecurityConfiguration {
    static final String DESK = EntraRoleAuthorities.authorityFor("DealDesk");

    @Bean
    OpenCrmSecurityCustomizer dealAllocationRules() {
        return rules -> rules.requestMatchers(DealAllocationController.PATH, DealAllocationController.PATH + "/**")
                .hasAuthority(DESK);
    }
}
