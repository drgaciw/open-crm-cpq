package com.opencrm.pricing.ratetier;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-337 (BC-03-12) RBAC rules for {@code /api/v1/pricing/rate-tiers/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/pricing/rate-tiers/evaluate} and {@code GET /api/v1/pricing/rate-tiers/**}:
 *       commercial roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin})
 *       and {@code Internal.Invoke}.</li>
 *   <li>{@code POST /api/v1/pricing/rate-tiers} and any other method under the rate-tiers path:
 *       {@code Admin} only.</li>
 * </ul>
 *
 * <p>Kept separate from {@code PricingRoleSecurityConfiguration} per Wave 08 ownership boundaries;
 * automatically picked up by {@code PricingRoleSecurityTest}'s {@code .*SecurityConfiguration} scan.</p>
 */
@Configuration(proxyBeanMethods = false)
class RateTierSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] READ_AND_EVALUATE_ROLES = {
            "CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"
    };

    @Bean
    OpenCrmSecurityCustomizer rateTierSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] readAndEvaluate = Stream.of(READ_AND_EVALUATE_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        RateTierController.PATH + "/evaluate",
                        RateTierController.PATH + "/evaluate/**")
                .hasAnyAuthority(readAndEvaluate)
                .requestMatchers(HttpMethod.GET,
                        RateTierController.PATH + "/**")
                .hasAnyAuthority(readAndEvaluate)
                .requestMatchers(
                        RateTierController.PATH,
                        RateTierController.PATH + "/**")
                .hasAuthority(admin);
    }
}
