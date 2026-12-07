package com.opencrm.pricebook.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-957: every write under the price-book and cost-book prefixes, and every cost read, needs the Admin role
 * (owner decision pending on the final role model). {@code /**} matches any depth, so entries and later
 * sub-resources are covered. List-price and entry reads keep the baseline authenticated rule. The gateway
 * {@code /api/v1/cpq/...} aliases are rewritten to these paths before they reach this service, and
 * {@code /internal/**} keeps its own internal-authority rule. A missing or unknown role is not Admin.
 */
@Configuration
public class PriceBookCostBookRoleRules {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    private static final HttpMethod[] WRITES = {
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    };

    @Bean
    OpenCrmSecurityCustomizer priceAndCostBookAdminOnly() {
        return rules -> {
            for (HttpMethod method : WRITES) {
                rules.requestMatchers(method, "/api/v1/price-books/**", "/api/v1/cost-books/**")
                        .hasAuthority(ADMIN);
            }
            // Method-less on purpose: HEAD and OPTIONS must not slip past a GET-only matcher.
            rules.requestMatchers("/api/v1/cost-books/**", "/api/v1/price-books/*/cost")
                    .hasAuthority(ADMIN);
        };
    }
}
