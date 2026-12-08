package com.opencrm.contract.documents.dryrun;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-551 RBAC rules for {@code /api/v1/contracts/lifecycle-dry-run/**} (ADR-016):
 * <ul>
 *   <li>{@code POST /preview} and {@code GET /reversibility/{documentId}}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Any other method or subpath under {@code /api/v1/contracts/lifecycle-dry-run/**}:
 *       {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class LifecycleDryRunSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer lifecycleDryRunSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST, LifecycleDryRunController.PATH + "/preview")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, LifecycleDryRunController.PATH + "/reversibility/*")
                .hasAnyAuthority(commercial)
                .requestMatchers(LifecycleDryRunController.PATH, LifecycleDryRunController.PATH + "/**")
                .hasAuthority(admin);
    }
}
