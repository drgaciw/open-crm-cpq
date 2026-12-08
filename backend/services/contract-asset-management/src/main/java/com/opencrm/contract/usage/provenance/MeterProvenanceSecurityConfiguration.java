package com.opencrm.contract.usage.provenance;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-570 RBAC rules for {@code /api/v1/contracts/usage-provenance/**} (ADR-016):
 * <ul>
 *   <li>{@code GET} reads and {@code POST /disputes}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Attest, correct, create snapshot, freeze snapshot, and catch-all methods: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class MeterProvenanceSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String BASE = "/api/v1/contracts/usage-provenance";

    @Bean
    OpenCrmSecurityCustomizer meterProvenanceSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET, BASE + "/**")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST, BASE + "/disputes")
                .hasAnyAuthority(commercial)
                .requestMatchers(BASE, BASE + "/**")
                .hasAuthority(admin);
    }
}
