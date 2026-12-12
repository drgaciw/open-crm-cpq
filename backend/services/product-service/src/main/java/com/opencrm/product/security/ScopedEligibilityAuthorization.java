package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;

/**
 * DRG-422 (A1.1..A1.2) security rules for scoped catalog eligibility endpoints (ADR-016).
 *
 * <ul>
 *   <li>Read-only evaluation {@code POST /api/v1/products/eligibility/evaluate} and
 *       {@code POST /api/v1/products/eligibility/re-evaluate} stay open to any authenticated caller
 *       (ordered ahead of {@link CatalogWriteRoleRules}'s broad {@code /api/v1/products/**} write rule,
 *       mirroring {@code POST /api/v1/configuration/validate}).</li>
 *   <li>All rule writes under {@code /api/v1/products/eligibility/rules/**} remain strictly {@code Admin}-only.</li>
 *   <li>{@code /internal/v1/products/eligibility/**} keeps {@code Internal.Invoke} from {@code libs/security}.</li>
 * </ul>
 */
@Configuration
public class ScopedEligibilityAuthorization {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    private static final HttpMethod[] WRITES = {
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    };

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    OpenCrmSecurityCustomizer scopedEligibilityRules() {
        return rules -> {
            rules.requestMatchers(HttpMethod.POST,
                            "/api/v1/products/eligibility/evaluate",
                            "/api/v1/products/eligibility/re-evaluate")
                    .authenticated();
            for (HttpMethod method : WRITES) {
                rules.requestMatchers(method,
                                "/api/v1/products/eligibility/rules",
                                "/api/v1/products/eligibility/rules/**")
                        .hasAuthority(ADMIN);
            }
        };
    }
}
