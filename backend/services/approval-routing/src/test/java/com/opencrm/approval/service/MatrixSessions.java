package com.opencrm.approval.service;

import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

/** Puts a caller with an Entra {@code tid} into the security context. */
final class MatrixSessions {

    static final String TENANT_A = "tenant-a";
    static final String TENANT_B = "tenant-b";

    private MatrixSessions() {
    }

    static String user(String name, String tenantId, String... roles) {
        return userInAccount(name, tenantId, null, roles);
    }

    static String userInAccount(String name, String tenantId, String accountId, String... roles) {
        Jwt.Builder builder = Jwt.withTokenValue("matrix-test")
                .header("alg", "none")
                .subject(name)
                .claim("oid", TestTokens.oidOf(name))
                .claim("azp", TestTokens.USER_CLIENT_ID)
                .claim("scp", TestTokens.USER_SCOPE)
                .claim("roles", List.of(roles))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            builder.claim("tid", tenantId);
        }
        if (accountId != null) {
            builder.claim(ApprovalPrincipal.ACCOUNT_CLAIM, accountId);
        }
        Jwt jwt = builder.build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, new EntraRoleAuthorities("roles").convert(jwt)));
        return TestTokens.oidOf(name);
    }

    static void service(String clientId) {
        serviceWithTenant(clientId, TENANT_A);
    }

    static void serviceWithTenant(String clientId, String tenantId) {
        Jwt.Builder builder = Jwt.withTokenValue("matrix-test")
                .header("alg", "none")
                .subject(clientId)
                .claim("oid", TestTokens.oidOf("service:" + clientId))
                .claim("azp", clientId)
                .claim("idtyp", "app")
                .claim("roles", List.of("Internal.Invoke"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            builder.claim("tid", tenantId);
        }
        Jwt jwt = builder.build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, new EntraRoleAuthorities("roles").convert(jwt)));
    }

    static void clear() {
        SecurityContextHolder.clearContext();
    }
}
