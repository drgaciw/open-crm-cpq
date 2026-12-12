package com.opencrm.pricing.rebate;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-499 RBAC rules for {@code /api/v1/pricing/rebates/**} (ADR-016).
 * Auto-discovered by {@code PricingRoleSecurityTest}'s {@code .*SecurityConfiguration} scan.
 */
@Configuration(proxyBeanMethods = false)
class RebateSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] PROGRAM_WRITERS = {"DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String[] ACCRUAL_WRITERS = {"DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"};
    private static final String[] READERS = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN, "Internal.Invoke"};

    @Bean
    OpenCrmSecurityCustomizer rebateSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] programWriters = authorities(PROGRAM_WRITERS);
        String[] accrualWriters = authorities(ACCRUAL_WRITERS);
        String[] readers = authorities(READERS);

        return rules -> rules
                .requestMatchers(HttpMethod.POST, RebateController.PATH + "/programs")
                .hasAnyAuthority(programWriters)
                .requestMatchers(HttpMethod.GET,
                        RebateController.PATH + "/programs",
                        RebateController.PATH + "/programs/*",
                        RebateController.PATH + "/partners/*/balance")
                .hasAnyAuthority(readers)
                .requestMatchers(HttpMethod.POST, RebateController.PATH + "/accruals")
                .hasAnyAuthority(accrualWriters)
                .requestMatchers(RebateController.PATH, RebateController.PATH + "/**")
                .hasAuthority(admin);
    }

    private static String[] authorities(String... roles) {
        return Stream.of(roles).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
