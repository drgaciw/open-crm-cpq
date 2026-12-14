package com.opencrm.authorization.security;

import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import com.opencrm.security.web.OpenCrmSecurityProperties.SecurityMode;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * DRG-965: whether the verified caller is an authorization administrator, used by {@code @PreAuthorize} on
 * {@code AuthorizationController}. The {@code libs/security} chain has already required {@code Internal.Invoke}; this
 * adds the client-id allowlist on top, by caller identity only (no account or owner scoping). The client id comes
 * from the signed token ({@code azp}, else {@code appid}), never from the request. An empty allowlist admits nobody.
 * In {@code dev} mode the chain permits everything and so does this, as for every other API (ADR-016 decision 4).
 */
@Component("authorizationAdministrators")
@EnableConfigurationProperties(AuthorizationAdministratorProperties.class)
public class AuthorizationAdministrators {

    private final List<String> clientIds;
    private final boolean devMode;

    public AuthorizationAdministrators(AuthorizationAdministratorProperties properties,
                                       OpenCrmSecurityProperties securityProperties, Environment environment) {
        this.clientIds = properties.getClientIds().stream()
                .filter(id -> id != null && !id.isBlank())
                .map(text -> text.trim())
                .toList();
        this.devMode = OpenCrmSecurityAutoConfiguration.mode(securityProperties, environment) == SecurityMode.DEV;
    }

    /** True for an allowlisted client's token; always true in dev mode; false for everything else. */
    public boolean permits(Authentication authentication) {
        if (devMode) {
            return true;
        }
        if (!(authentication instanceof JwtAuthenticationToken token) || !authentication.isAuthenticated()) {
            return false;
        }
        String clientId = clientId(token.getToken());
        return clientId != null && clientIds.stream().anyMatch(clientId::equalsIgnoreCase);
    }

    private static String clientId(Jwt jwt) {
        String azp = jwt.getClaimAsString("azp");
        String id = azp != null && !azp.isBlank() ? azp : jwt.getClaimAsString("appid");
        return id == null || id.isBlank() ? null : id.trim();
    }
}
