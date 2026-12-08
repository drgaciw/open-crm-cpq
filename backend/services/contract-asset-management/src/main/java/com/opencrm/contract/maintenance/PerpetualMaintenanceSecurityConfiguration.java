package com.opencrm.contract.maintenance;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-556 RBAC rules for {@code /api/v1/contracts/{contractId}/license-lines/**} (ADR-016):
 * <ul>
 *   <li>{@code GET} list and {@code POST /renewal-eligibility}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>{@code POST} register licensed line and catch-all methods: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class PerpetualMaintenanceSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String LICENSE_LINES_PATTERN = "/api/v1/contracts/*/license-lines";

    @Bean
    OpenCrmSecurityCustomizer perpetualMaintenanceSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET, LICENSE_LINES_PATTERN)
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST, LICENSE_LINES_PATTERN + "/renewal-eligibility")
                .hasAnyAuthority(commercial)
                .requestMatchers(LICENSE_LINES_PATTERN, LICENSE_LINES_PATTERN + "/**")
                .hasAuthority(admin);
    }
}
