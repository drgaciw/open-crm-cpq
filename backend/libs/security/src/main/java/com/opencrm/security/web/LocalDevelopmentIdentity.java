package com.opencrm.security.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

final class LocalDevelopmentIdentity extends OncePerRequestFilter {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final List<SimpleGrantedAuthority> USER_AUTHORITIES = List.of(
            "CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin", "InstalledBase.Read", "SalesOps.AccountMerge")
            .stream().map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();

    private final String tenantId;

    private LocalDevelopmentIdentity(String tenantId) {
        this.tenantId = tenantId;
    }

    static Optional<LocalDevelopmentIdentity> create(OpenCrmSecurityProperties properties, Environment environment) {
        return LocalDevelopmentSettings.tenantId(properties, environment).map(LocalDevelopmentIdentity::new);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getRemoteAddr() == null || !LOOPBACK.contains(request.getRemoteAddr())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Local development identity requires loopback");
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.equals("/internal") && !path.startsWith("/internal/")
                && request.getHeader(HttpHeaders.AUTHORIZATION) == null
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            Jwt jwt = Jwt.withTokenValue("local-development-only")
                    .header("alg", "none")
                    .subject("local-development")
                    .claim("tid", tenantId)
                    .claim("scp", "access_as_user")
                    .build();
            SecurityContextHolder.getContext().setAuthentication(
                    new LocalDevelopmentAuthentication(jwt, USER_AUTHORITIES));
        }
        chain.doFilter(request, response);
    }
}
