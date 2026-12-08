package com.opencrm.contract.restructure;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-559 RBAC rules for {@code /api/v1/contracts/restructure/**} (ADR-016):
 * <ul>
 *   <li>{@code POST /api/v1/contracts/restructure/plan}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Any other method or subpath under {@code /api/v1/contracts/restructure/**}:
 *       {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class RestructureSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer restructureSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST, RestructurePlanController.PATH + "/plan")
                .hasAnyAuthority(commercial)
                .requestMatchers(RestructurePlanController.PATH, RestructurePlanController.PATH + "/**")
                .hasAuthority(admin);
    }
}
