package com.opencrm.pricing.arrbridge;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-575 RBAC rules for {@code /api/v1/pricing/arr-bridge/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/pricing/arr-bridge/evaluate}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}) and
 *       {@code Internal.Invoke}.</li>
 *   <li>Any other method or subpath under {@code /api/v1/pricing/arr-bridge/**}: {@code Admin} only.</li>
 * </ul>
 *
 * <p>Auto-discovered by {@code PricingRoleSecurityTest}'s {@code .*SecurityConfiguration} scan.</p>
 */
@Configuration(proxyBeanMethods = false)
class ArrBridgeSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] EVALUATE_ROLES = {
            "CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"
    };

    @Bean
    OpenCrmSecurityCustomizer arrBridgeSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] evaluate = Stream.of(EVALUATE_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        ArrBridgeController.PATH + "/evaluate",
                        ArrBridgeController.PATH + "/evaluate/**")
                .hasAnyAuthority(evaluate)
                .requestMatchers(
                        ArrBridgeController.PATH,
                        ArrBridgeController.PATH + "/**")
                .hasAuthority(admin);
    }
}
