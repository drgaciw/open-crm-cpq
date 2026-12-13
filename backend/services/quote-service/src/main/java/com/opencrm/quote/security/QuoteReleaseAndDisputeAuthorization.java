package com.opencrm.quote.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-421 / DRG-576 / DRG-599 explicit role authorization for commercial release management,
 * continuation relationship decisions, and amendment SKU mapping dispute workflows.
 *
 * <p>Enforces role separation at the HTTP chain boundary: Sales ({@code CPQ.User}) may initiate
 * mapping disputes, while only {@code ProductAdmin} / {@code Admin} may resolve them.</p>
 */
@Configuration
public class QuoteReleaseAndDisputeAuthorization {

    private static final String[] COMMERCIAL = {
            EntraRoleAuthorities.authorityFor("CPQ.User"),
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            EntraRoleAuthorities.authorityFor("Admin")
    };

    private static final String[] RELEASE_APPROVERS = {
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            EntraRoleAuthorities.authorityFor("Admin")
    };

    private static final String[] PRODUCT_ADMINS = {
            EntraRoleAuthorities.authorityFor("Admin")
    };

    @Bean
    OpenCrmSecurityCustomizer quoteReleaseAndDisputeRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/commercial-releases/promote",
                        "/api/v1/commercial-releases/rollback")
                .hasAnyAuthority(RELEASE_APPROVERS)
                .requestMatchers(HttpMethod.POST, "/api/v1/commercial-releases/publish")
                .hasAnyAuthority(PRODUCT_ADMINS)
                .requestMatchers(HttpMethod.GET, "/api/v1/commercial-releases/**")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers(HttpMethod.POST, "/api/v1/commercial-releases/bindings")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers("/api/v1/commercial-releases", "/api/v1/commercial-releases/**")
                .denyAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/continuation-relationships/evaluate")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers(HttpMethod.GET, "/api/v1/continuation-relationships/**")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers("/api/v1/continuation-relationships", "/api/v1/continuation-relationships/**")
                .denyAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/amendment-mapping-disputes/*/lines/*/resolve")
                .hasAnyAuthority(PRODUCT_ADMINS)
                .requestMatchers(HttpMethod.POST, "/api/v1/amendment-mapping-disputes/*/lines/*/dispute")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers(HttpMethod.GET, "/api/v1/amendment-mapping-disputes/**")
                .hasAnyAuthority(COMMERCIAL)
                .requestMatchers("/api/v1/amendment-mapping-disputes", "/api/v1/amendment-mapping-disputes/**")
                .denyAll();
    }
}
