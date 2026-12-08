package com.opencrm.crm.reforecast;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.stream.Stream;

/**
 * DRG-600 commercial role authorization for {@code /api/v1/deals/reforecast/**}.
 *
 * <p>Matches CRM {@code Access.COMMERCIAL} roles ({@code CPQ.User}, {@code DealDesk},
 * {@code SalesVP}, {@code CFO}, {@code Admin}); refuses anonymous callers (401), roleless
 * tokens (403), {@code Internal.Invoke} (403), and {@code SalesOps.AccountMerge} (403).
 */
@Configuration(proxyBeanMethods = false)
class AmendmentReforecastSecurityConfiguration {

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};

    @Bean
    OpenCrmSecurityCustomizer amendmentReforecastRoleRules() {
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(AmendmentReforecastController.PATH, AmendmentReforecastController.PATH + "/**")
                .hasAnyAuthority(commercial);
    }
}
