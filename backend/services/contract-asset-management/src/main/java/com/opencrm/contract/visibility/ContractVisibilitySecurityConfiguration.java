package com.opencrm.contract.visibility;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-595 RBAC rules for {@code /api/v1/contracts/{contractId}/visibility/**} and
 * {@code /api/v1/contracts/{contractId}/ownership} using the existing ADR-016 5-role
 * Entra catalog (zero new Entra roles, single baseline security filter chain).
 */
@Configuration(proxyBeanMethods = false)
class ContractVisibilitySecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer contractVisibilitySecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/contracts/*/visibility/evaluate")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, "/api/v1/contracts/*/visibility/audit")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, "/api/v1/contracts/*/ownership")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.PUT, "/api/v1/contracts/*/ownership")
                .hasAnyAuthority(commercial)
                .requestMatchers(
                        "/api/v1/contracts/*/visibility",
                        "/api/v1/contracts/*/visibility/**",
                        "/api/v1/contracts/*/ownership",
                        "/api/v1/contracts/*/ownership/**")
                .hasAuthority(admin);
    }
}
