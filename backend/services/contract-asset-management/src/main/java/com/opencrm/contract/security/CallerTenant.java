package com.opencrm.contract.security;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.UUID;

/**
 * The tenant of the verified token ({@code tid}) for subscription and amendment calls (DRG-958). Access control is by
 * role plus tenant only: there is no account or owner scoping and no {@code account_id} claim.
 * <ul>
 *   <li>no JWT (dev permit-all, unit tests, event consumers and schedulers): not scoped, {@link #currentOrNull()} is null;</li>
 *   <li>a JWT without a GUID {@code tid}: 403 {@code TENANT_REQUIRED};</li>
 *   <li>a row of another tenant, and a row without a tenant, is hidden: callers answer 404, as for a missing row.</li>
 * </ul>
 * Tenant is never read from a header or a body.
 */
public final class CallerTenant {

    private CallerTenant() {
    }

    /** The caller's tenant, or null when the call carries no JWT. */
    public static UUID currentOrNull() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !authentication.isAuthenticated()) {
            return null;
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        try {
            if (tid == null || tid.isBlank()) {
                throw new IllegalArgumentException("missing tenant");
            }
            return UUID.fromString(tid.strip());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
    }

    /** The caller's tenant for a route that cannot run unscoped: no JWT is 401. */
    public static UUID required() {
        UUID tenant = currentOrNull();
        if (tenant == null) {
            throw new BusinessException("Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        return tenant;
    }

    /** Whether a row owned by {@code rowTenant} is visible to the caller: unscoped sees all, scoped sees its own only. */
    public static boolean visible(UUID rowTenant) {
        UUID tenant = currentOrNull();
        return tenant == null || tenant.equals(rowTenant);
    }
}
