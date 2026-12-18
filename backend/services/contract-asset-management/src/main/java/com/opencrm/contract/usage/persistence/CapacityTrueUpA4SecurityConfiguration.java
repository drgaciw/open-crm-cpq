package com.opencrm.contract.usage.persistence;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-1034 / DRG-570 RBAC authorization for {@code /api/v1/contracts/true-up-a4/**} (ADR-016):
 * <ul>
 *   <li>Reads ({@code GET /assessments/**}): commercial roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP},
 *       {@code CFO}, {@code Admin}).</li>
 *   <li>Writes ({@code POST /snapshots/{id}/assess}, {@code POST /assessments/{id}/corrections}): {@code Admin} only.</li>
 *   <li>All other methods/paths under {@code /api/v1/contracts/true-up-a4/**}: denied fail-closed.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class CapacityTrueUpA4SecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer trueUpA4SecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET,
                        CapacityTrueUpA4Controller.BASE_PATH + "/assessments/**")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST,
                        CapacityTrueUpA4Controller.BASE_PATH + "/snapshots/*/assess",
                        CapacityTrueUpA4Controller.BASE_PATH + "/assessments/*/corrections")
                .hasAuthority(admin)
                .requestMatchers(
                        CapacityTrueUpA4Controller.BASE_PATH,
                        CapacityTrueUpA4Controller.BASE_PATH + "/**")
                .denyAll();
    }
}
