package com.opencrm.pricing.decision;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-612 RBAC rules for {@code /api/v1/pricing/decisions/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/pricing/decisions/confirm}, {@code GET /api/v1/pricing/decisions/{id}}, and
 *       {@code POST /api/v1/pricing/decisions/{id}/verify-digest}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}) and
 *       {@code Internal.Invoke}.</li>
 *   <li>Any other method or subpath under {@code /api/v1/pricing/decisions/**}: {@code Admin} only.</li>
 * </ul>
 *
 * <p>Auto-discovered by {@code PricingRoleSecurityTest}'s {@code .*SecurityConfiguration} scan.</p>
 */
@Configuration(proxyBeanMethods = false)
class CommercialDecisionSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] DECISION_ROLES = {
            "CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"
    };

    @Bean
    OpenCrmSecurityCustomizer commercialDecisionSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] decisionRoles = Stream.of(DECISION_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        CommercialDecisionController.PATH + "/confirm",
                        CommercialDecisionController.PATH + "/*/verify-digest")
                .hasAnyAuthority(decisionRoles)
                .requestMatchers(HttpMethod.GET,
                        CommercialDecisionController.PATH + "/*")
                .hasAnyAuthority(decisionRoles)
                .requestMatchers(
                        CommercialDecisionController.PATH,
                        CommercialDecisionController.PATH + "/**")
                .hasAuthority(admin);
    }
}
