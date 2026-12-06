package com.opencrm.configuration.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-427: role rule for ApplyDefaults. Existing ADR-016 app roles only (the commercial set quote-service and pricing
 * use); the mapping is a proposal pending owner decision. Access control is by role alone: no account or owner
 * claim. The other session routes keep their current rules (their role question is a separate owner decision). In
 * {@code dev} mode the chain permits everything, as for every other API.
 */
@Configuration(proxyBeanMethods = false)
class ConfigurationRoleSecurityConfiguration {

    static final String[] ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO"};

    @Bean
    OpenCrmSecurityCustomizer applyDefaultsRoleRule() {
        String[] authorities = Stream.of(ROLES).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/configurations/*/defaults")
                .hasAnyAuthority(authorities);
    }
}
