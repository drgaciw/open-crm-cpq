package com.opencrm.configuration.session;

import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Entra {@code tid} of the current user token, recorded on a configuration session at StartSession
 * (DRG-424). Service tokens, anonymous callers, and dev-mode principals have none. A blank claim is
 * stored as null. Never read from a request body. Mirrors {@code quote-service}'s
 * {@code QuoteTenantResolver} convention.
 */
public final class ConfigurationSessionTenantResolver {

    private ConfigurationSessionTenantResolver() {
    }

    public static String currentTenantId() {
        return SecurityUtils.getCurrentUser()
                .map(userContext -> userContext.getTenantId())
                .filter(value -> value != null && !value.isBlank())
                .map(text -> text.strip())
                .orElse(null);
    }

    /**
     * Tenant for the rule caches: as {@link #currentTenantId()}, but a service token's {@code tid} claim is read
     * from the JWT as well (service callers have no {@link UserContext}). Null when there is none; callers must
     * not cache for a null tenant.
     */
    public static String currentCacheTenantId() {
        String userTenant = currentTenantId();
        if (userTenant != null) {
            return userTenant;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            String tid = jwtAuth.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                return tid.strip();
            }
        }
        return null;
    }
}
