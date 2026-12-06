package com.opencrm.contract.obligation;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fail-closed default for the obligation routes while D4 of the DRG-463 brief is open: recording, reading and
 * fulfilling an obligation need the ADR-016 app role {@code Admin} ({@code ROLE_ADMIN}). CAM's other
 * {@code /api/v1} write routes have no role rule to reuse. drg may relax this through D4. As for other APIs,
 * {@code dev} mode permits everything.
 */
@Configuration(proxyBeanMethods = false)
class ObligationSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer obligationsAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers("/api/v1/contracts/*/obligations", "/api/v1/obligations/**")
                .hasAuthority(authority);
    }
}
