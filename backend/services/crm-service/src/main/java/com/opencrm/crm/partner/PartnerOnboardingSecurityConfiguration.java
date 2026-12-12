package com.opencrm.crm.partner;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-496 / BC-16-01 fail-closed RBAC rules for {@code /api/v1/organizations/partners/**}
 * mounted onto the single ADR-016 security filter chain via {@link OpenCrmSecurityCustomizer}.
 *
 * <p>Ordered ahead of {@code CrmSecurityConfiguration} so partner writes are never shadowed by the
 * broader {@code /api/v1/organizations/**} commercial matcher:
 * <ul>
 *   <li>{@code GET} partner reads, scope reads, and access checks: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>{@code POST}/{@code PUT} partner onboarding, scope assignment, and status changes: {@code Admin} only.</li>
 *   <li>All other verbs/paths under {@code /api/v1/organizations/partners/**}: denied fail-closed.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class PartnerOnboardingSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    OpenCrmSecurityCustomizer partnerOnboardingRoleRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.GET,
                        PartnerOnboardingController.PATH,
                        PartnerOnboardingController.PATH + "/*",
                        PartnerOnboardingController.PATH + "/*/scopes",
                        PartnerOnboardingController.PATH + "/*/access-check")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST,
                        PartnerOnboardingController.PATH,
                        PartnerOnboardingController.PATH + "/*/scopes")
                .hasAuthority(admin)
                .requestMatchers(HttpMethod.PUT,
                        PartnerOnboardingController.PATH + "/*/status")
                .hasAuthority(admin)
                .requestMatchers(PartnerOnboardingController.PATH, PartnerOnboardingController.PATH + "/**")
                .denyAll();
    }
}
