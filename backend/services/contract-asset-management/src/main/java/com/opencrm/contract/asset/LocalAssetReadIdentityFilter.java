package com.opencrm.contract.asset;

import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Provides a fixed test identity for anonymous, loopback-only asset reads in the local dev stack. */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "opencrm.assets.local-read.enabled", havingValue = "true")
@Order(Ordered.LOWEST_PRECEDENCE)
final class LocalAssetReadIdentityFilter extends OncePerRequestFilter {
    private static final String ASSET_PATH = "/api/v1/assets";
    private final UUID tenant;

    LocalAssetReadIdentityFilter(@Value("${opencrm.assets.local-read.tenant}") UUID tenant,
                                 @Value("${server.address:}") String bindAddress,
                                 @Value("${opencrm.security.mode:jwt}") String securityMode) {
        if (!"127.0.0.1".equals(bindAddress) || !"dev".equals(securityMode)) {
            throw new IllegalStateException("Local asset reads require a loopback bind and explicit dev security mode");
        }
        this.tenant = tenant;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !"GET".equals(request.getMethod())
                || !(path.equals(ASSET_PATH) || path.startsWith(ASSET_PATH + "/"))
                || !"127.0.0.1".equals(request.getRemoteAddr())
                || SecurityUtils.isAuthenticated();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var prior = SecurityContextHolder.getContext();
        var local = SecurityContextHolder.createEmptyContext();
        // This is an in-process fixture. The endpoint does not accept it as a bearer token.
        Jwt identity = Jwt.withTokenValue("local-asset-reader").header("alg", "none")
                .subject("local-asset-reader").claim("tid", tenant.toString()).claim("scp", "asset.read").build();
        local.setAuthentication(new JwtAuthenticationToken(identity,
                List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor("InstalledBase.Read")))));
        SecurityContextHolder.setContext(local);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.setContext(prior);
        }
    }
}
