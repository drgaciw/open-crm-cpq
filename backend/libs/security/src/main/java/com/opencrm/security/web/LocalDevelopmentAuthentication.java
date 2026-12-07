package com.opencrm.security.web;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;

/** An unverified identity for an isolated local stack; it must never be relayed as a bearer token. */
public final class LocalDevelopmentAuthentication extends JwtAuthenticationToken {
    public LocalDevelopmentAuthentication(Jwt jwt, Collection<? extends GrantedAuthority> authorities) {
        super(jwt, authorities);
    }
}
