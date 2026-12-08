package com.opencrm.contract.precedence;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-592 RBAC rules for {@code /api/v1/contracts/{contractId}/precedence/**} (ADR-016):
 * <ul>
 *   <li>{@code GET /api/v1/contracts/{contractId}/precedence}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>{@code POST /api/v1/contracts/{contractId}/precedence/transfer} and all other methods: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class ContractPrecedenceSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String PRECEDENCE_PATTERN = "/api/v1/contracts/*/precedence";

    @Bean
    OpenCrmSecurityCustomizer contractPrecedenceSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET, PRECEDENCE_PATTERN)
                .hasAnyAuthority(commercial)
                .requestMatchers(PRECEDENCE_PATTERN, PRECEDENCE_PATTERN + "/**")
                .hasAuthority(admin);
    }
}
