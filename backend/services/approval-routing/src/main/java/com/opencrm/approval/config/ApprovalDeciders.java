package com.opencrm.approval.config;

import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import com.opencrm.security.web.OpenCrmSecurityProperties.SecurityMode;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Locale;

/**
 * DRG-1036: whether the verified service caller is allowlisted to decide or read amendment approvals on
 * behalf of the quote-service BFF. Requires {@code Internal.Invoke} and a client id on the dedicated
 * {@code opencrm.approvals.deciders.client-ids} allowlist, taken strictly from the signed token ({@code azp},
 * else {@code appid}). Completely independent from {@link ApprovalSubmitters}. An empty allowlist fails closed.
 *
 * <p>C-4: the allowlist is pinned to a single caller, the quote-service BFF. It names at most one client id
 * (repeats of the same id, in any case, and blank entries are ignored). A second, different id refuses to start
 * rather than widening who may decide an amendment.</p>
 */
public class ApprovalDeciders {

    private final List<String> clientIds;
    private final boolean devMode;
    private final String internalAuthority = EntraRoleAuthorities.authorityFor("Internal.Invoke");

    public ApprovalDeciders(ApprovalDeciderProperties properties, OpenCrmSecurityProperties securityProperties,
                            Environment environment) {
        List<String> configured = properties.getClientIds() == null ? List.of() : properties.getClientIds();
        this.clientIds = configured.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(text -> text.trim())
                .map(id -> id.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        if (this.clientIds.size() > 1) {
            throw new IllegalStateException("opencrm.approvals.deciders.client-ids is pinned to the quote-service BFF"
                    + " and accepts one client id; " + this.clientIds.size() + " were configured (DRG-1036 C-4)");
        }
        this.devMode = OpenCrmSecurityAutoConfiguration.mode(securityProperties, environment) == SecurityMode.DEV;
    }

    public boolean permits(Authentication authentication) {
        if (devMode) {
            return true;
        }
        if (!(authentication instanceof JwtAuthenticationToken token) || !authentication.isAuthenticated()) {
            return false;
        }
        if (authentication.getAuthorities().stream().noneMatch(a -> internalAuthority.equals(a.getAuthority()))) {
            return false;
        }
        Jwt jwt = token.getToken();
        if (!SecurityUtils.isAppOnly(jwt)) {
            return false;
        }
        String azp = jwt.getClaimAsString("azp");
        String id = azp != null && !azp.isBlank() ? azp : jwt.getClaimAsString("appid");
        return id != null && !id.isBlank() && clientIds.stream().anyMatch(id.trim()::equalsIgnoreCase);
    }
}
