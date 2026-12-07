package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-314 P8: TagVersion and ActivateVersion are Admin-only (ADR-016); reads keep the baseline authenticated rule.
 * The rule runs in the filter chain, before any controller or tenant lookup, so a caller without the role gets
 * 403 whether or not the version exists in their tenant. A missing or unknown role is not Admin.
 *
 * <p>It lives in this package like every other customizer of the service, so {@code CatalogRoleRulesFitnessTest}
 * discovers the new write routes and asserts they are refused for CPQ.User, roleless and internal-invoke tokens.
 *
 * <p>Who may activate is a decision for DRG-315 (F1: Admin proposes, DealDesk/SalesVP/CFO decide); until then
 * only Admin may write.
 */
@Configuration
public class ModelVersionWriteAuthorization {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    private static final HttpMethod[] WRITES = {
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    };

    @Bean
    OpenCrmSecurityCustomizer modelVersionWritesAdminOnly() {
        return rules -> {
            for (HttpMethod method : WRITES) {
                rules.requestMatchers(method, "/api/v1/model-versions/**").hasAuthority(ADMIN);
            }
        };
    }
}
