package com.opencrm.contract.coterm;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-554 RBAC rules for {@code /api/v1/contracts/coterm/**} (ADR-016):
 * <ul>
 *   <li>{@code POST /api/v1/contracts/coterm/evaluate}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Catch-all under {@code /api/v1/contracts/coterm/**}: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class CoTermSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String BASE = "/api/v1/contracts/coterm";

    @Bean
    OpenCrmSecurityCustomizer coTermSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST, BASE + "/evaluate")
                .hasAnyAuthority(commercial)
                .requestMatchers(BASE, BASE + "/**")
                .hasAuthority(admin);
    }
}
