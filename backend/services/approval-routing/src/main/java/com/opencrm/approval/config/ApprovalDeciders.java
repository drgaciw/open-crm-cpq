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

/**
 * DRG-1036: whether the verified service caller is allowlisted to decide or read amendment approvals on
 * behalf of the quote-service BFF. Requires {@code Internal.Invoke} and a client id on the dedicated
 * {@code opencrm.approvals.deciders.client-ids} allowlist, taken strictly from the signed token ({@code azp},
 * else {@code appid}). Completely independent from {@link ApprovalSubmitters}. An empty allowlist fails closed.
 */
public class ApprovalDeciders {

    private final List<String> clientIds;
    private final boolean devMode;
    private final String internalAuthority = EntraRoleAuthorities.authorityFor("Internal.Invoke");

    public ApprovalDeciders(ApprovalDeciderProperties properties, OpenCrmSecurityProperties securityProperties,
                            Environment environment) {
        this.clientIds = properties.getClientIds().stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .toList();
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
