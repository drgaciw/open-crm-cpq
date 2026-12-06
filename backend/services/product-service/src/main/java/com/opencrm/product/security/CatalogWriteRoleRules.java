package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-957: every write under the catalog prefixes needs the Admin role (the owner still decides which roles each
 * route needs). {@code /**} matches any depth. Reads keep the baseline authenticated rule, and the read-only
 * {@code POST /api/v1/configuration/validate} stays open to any authenticated caller because only
 * {@code /configuration/rules/**} is gated. The gateway {@code /api/v1/cpq/...} aliases are rewritten to these
 * paths before they reach this service. A missing or unknown role is not Admin.
 */
@Configuration
public class CatalogWriteRoleRules {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    private static final HttpMethod[] WRITES = {
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    };

    @Bean
    OpenCrmSecurityCustomizer catalogWriteAdminOnly() {
        return rules -> {
            for (HttpMethod method : WRITES) {
                rules.requestMatchers(method,
                                "/api/v1/products/**",
                                "/api/v1/catalog/**",
                                "/api/v1/product-bundles/**",
                                "/api/v1/product-options/**",
                                "/api/v1/product-attributes/**",
                                "/api/v1/configuration/rules/**")
                        .hasAuthority(ADMIN);
            }
        };
    }
}
