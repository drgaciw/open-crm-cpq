package com.opencrm.quote.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-612 (Decision A3.1..A3.4) explicit role authorization for {@code /api/v1/commercial-decision-audits/**}.
 * Uses registered ADR-016 Entra app roles only.
 */
@Configuration
public class CommercialDecisionAuditAuthorization {

    private static final String[] COMMERCIAL = {
            EntraRoleAuthorities.authorityFor("CPQ.User"),
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            EntraRoleAuthorities.authorityFor("Admin")
    };

    private static final String[] AUDIT_WRITERS = {
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            EntraRoleAuthorities.authorityFor("Admin")
    };

    @Bean
    OpenCrmSecurityCustomizer commercialDecisionAuditRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/commercial-decision-audits")
                .hasAnyAuthority(AUDIT_WRITERS)
                .requestMatchers(HttpMethod.GET, "/api/v1/commercial-decision-audits/**")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers("/api/v1/commercial-decision-audits", "/api/v1/commercial-decision-audits/**")
                .denyAll();
    }
}
