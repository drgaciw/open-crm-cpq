package com.opencrm.approval.config;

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
 * DRG-980: whether the verified caller may submit approvals. It needs the {@code Internal.Invoke} app role and a
 * client id on the allowlist, taken from the signed token ({@code azp}, else {@code appid}), never from the request.
 * An empty allowlist admits nobody. In {@code dev} mode the chain permits everything and so does this.
 */
public class ApprovalSubmitters {

    private final List<String> clientIds;
    private final boolean devMode;
    private final String internalAuthority = EntraRoleAuthorities.authorityFor("Internal.Invoke");

    public ApprovalSubmitters(ApprovalSubmitterProperties properties, OpenCrmSecurityProperties securityProperties,
                              Environment environment) {
        this.clientIds = properties.getClientIds().stream()
                .filter(id -> id != null && !id.isBlank())
                .map(text -> text.trim())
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
        String azp = jwt.getClaimAsString("azp");
        String id = azp != null && !azp.isBlank() ? azp : jwt.getClaimAsString("appid");
        return id != null && !id.isBlank() && clientIds.stream().anyMatch(id.trim()::equalsIgnoreCase);
    }
}
