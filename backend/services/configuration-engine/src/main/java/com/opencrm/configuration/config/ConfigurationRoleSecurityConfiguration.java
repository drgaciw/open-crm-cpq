package com.opencrm.configuration.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * Role rules for the configuration session API (DRG-427 ApplyDefaults, DRG-973 every other session route). Existing
 * ADR-016 app roles only (the commercial set quote-service and pricing use); the mapping is a proposal pending owner
 * decision. Access control is by role alone: no account or owner claim, and no owner check in the service (drg ruling
 * 2026-12-06); the tenant check in the service still returns 404 across tenants.
 *
 * <p>Method-less and fail closed: everything under {@code /api/v1/configurations} needs one of the roles, except the
 * explicit carve-outs, which keep the rule they had before (any authenticated caller): GET (session reads, list,
 * compare) and the stateless {@code /evaluate}. A new verb or route under the base therefore needs a role until
 * someone decides otherwise; {@code ConfigurationRouteDriftTest} fails when a route is added without a listed rule. In
 * {@code dev} mode the chain permits everything, as for every other API.
 */
@Configuration(proxyBeanMethods = false)
class ConfigurationRoleSecurityConfiguration {

    static final String[] ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO"};

    private static final String BASE = "/api/v1/configurations";

    @Bean
    OpenCrmSecurityCustomizer configurationSessionRoleRules() {
        String[] authorities = Stream.of(ROLES).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
        return rules -> rules
                // First match wins: carve-outs before the role rule.
                .requestMatchers(BASE + "/evaluate").authenticated()
                .requestMatchers(HttpMethod.GET, BASE, BASE + "/**").authenticated()
                .requestMatchers(BASE, BASE + "/**").hasAnyAuthority(authorities);
    }
}
