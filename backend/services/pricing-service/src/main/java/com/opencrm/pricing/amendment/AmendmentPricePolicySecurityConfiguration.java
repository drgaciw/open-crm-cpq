package com.opencrm.pricing.amendment;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-550 RBAC rules for {@code /api/v1/pricing/amendments/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/pricing/amendments/evaluate}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin})
 *       and {@code Internal.Invoke}.</li>
 *   <li>Any other method or subpath under {@code /api/v1/pricing/amendments/**}:
 *       {@code Admin} only.</li>
 * </ul>
 *
 * <p>Auto-discovered by {@code PricingRoleSecurityTest}'s {@code .*SecurityConfiguration} scan.</p>
 */
@Configuration(proxyBeanMethods = false)
class AmendmentPricePolicySecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] EVALUATE_ROLES = {
            "CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"
    };

    @Bean
    OpenCrmSecurityCustomizer amendmentPricePolicySecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] evaluate = Stream.of(EVALUATE_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        AmendmentPricePolicyController.PATH + "/evaluate",
                        AmendmentPricePolicyController.PATH + "/evaluate/**")
                .hasAnyAuthority(evaluate)
                .requestMatchers(
                        AmendmentPricePolicyController.PATH,
                        AmendmentPricePolicyController.PATH + "/**")
                .hasAuthority(admin);
    }
}
