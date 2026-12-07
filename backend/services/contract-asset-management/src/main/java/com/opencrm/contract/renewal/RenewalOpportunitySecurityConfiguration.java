package com.opencrm.contract.renewal;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fail-closed {@code Admin} security gate for DRG-462 / BC-07-05 renewal candidate and opportunity endpoints,
 * matching sibling BC-07 {@code ObligationSecurityConfiguration} ({@code DEC-006 OD-W03-3(c)}).
 */
@Configuration(proxyBeanMethods = false)
class RenewalOpportunitySecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer renewalOpportunitiesAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers(
                        "/api/v1/contracts/renewal-candidates",
                        "/api/v1/contracts/*/renewal-opportunity")
                .hasAuthority(authority);
    }
}
