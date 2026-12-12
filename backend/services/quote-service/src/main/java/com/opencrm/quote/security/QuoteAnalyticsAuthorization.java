package com.opencrm.quote.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-501 / DRG-502: explicit role rules for quote analytics read endpoints.
 * Commercial and executive roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin})
 * may query cycle-time and discount/margin erosion reports within their own verified tenant. Roleless users,
 * unrelated roles, {@code Internal.Invoke} app-only tokens, and non-GET requests are refused fail-closed.
 */
@Configuration
public class QuoteAnalyticsAuthorization {

    private static final String[] ANALYTICS_READERS = {
            EntraRoleAuthorities.authorityFor("CPQ.User"),
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            EntraRoleAuthorities.authorityFor("Admin")
    };

    @Bean
    OpenCrmSecurityCustomizer quoteAnalyticsRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.GET,
                        "/api/v1/quotes/analytics/cycle-stats",
                        "/api/v1/quotes/analytics/erosion-report")
                .hasAnyAuthority(ANALYTICS_READERS)
                .requestMatchers("/api/v1/quotes/analytics", "/api/v1/quotes/analytics/**")
                .denyAll();
    }
}
