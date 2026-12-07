package com.opencrm.pricing.execution;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Replay re-runs pricing over a recorded calculation, including Finance-derived inputs, and is a diagnostic tool, so
 * it needs the ADR-016 app role {@code Admin} ({@code ROLE_ADMIN}), as cost basis and price optimization do. Service
 * tokens ({@code Internal.Invoke}) are not admitted. In {@code dev} mode the chain permits everything, as for every
 * other API.
 */
@Configuration(proxyBeanMethods = false)
class CalculationTraceSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer calculationTraceAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules.requestMatchers(CalculationTraceController.PATH + "/**").hasAuthority(authority);
    }
}
