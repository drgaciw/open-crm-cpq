package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-576 + DRG-599 security rules for product relationships, eligibility, and sales disputes (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/product-relationships/{id}/disputes}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}) may open a dispute;
 *       roleless and {@code Internal.Invoke} tokens are refused (403).</li>
 *   <li>All other writes under {@code /api/v1/product-relationships/**} (including create, activate, retire,
 *       and {@code /resolve}) and {@code /api/v1/product-eligibility/**} are strictly {@code Admin}-only.</li>
 *   <li>GET reads keep the baseline authenticated rule; {@code /internal/**} keeps {@code Internal.Invoke}.</li>
 * </ul>
 *
 * <p>Lives in {@code com.opencrm.product.security} so {@code CatalogRoleRulesFitnessTest} scans it automatically.
 */
@Configuration
public class ProductRelationshipAuthorization {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    static final String[] COMMERCIAL_DISPUTE_ROLES = {
            EntraRoleAuthorities.authorityFor("CPQ.User"),
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            ADMIN
    };

    private static final HttpMethod[] WRITES = {
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    };

    @Bean
    OpenCrmSecurityCustomizer productRelationshipRules() {
        return rules -> {
            rules.requestMatchers(HttpMethod.POST, "/api/v1/product-relationships/*/disputes")
                    .hasAnyAuthority(COMMERCIAL_DISPUTE_ROLES);
            for (HttpMethod method : WRITES) {
                rules.requestMatchers(method,
                                "/api/v1/product-relationships/**",
                                "/api/v1/product-eligibility/**")
                        .hasAuthority(ADMIN);
            }
        };
    }
}
