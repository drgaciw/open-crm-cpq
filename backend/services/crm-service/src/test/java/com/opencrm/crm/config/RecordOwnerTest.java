package com.opencrm.crm.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-961 slice B: the owner is recorded from the caller on create, never enforced. */
public class RecordOwnerTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** Signs in a person (delegated token with {@code scp}) with the given {@code oid}. */
    public static void signInUser(String oid) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("sub-" + oid).claim("oid", oid)
                .claim("scp", "access_as_user").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, java.util.List.of()));
    }

    /** Signs in a service caller (application token, no {@code scp}). */
    public static void signInService() {
        Jwt app = Jwt.withTokenValue("t").header("alg", "none").subject("svc").claim("azp", "worker")
                .claim("idtyp", "app").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(app, java.util.List.of()));
    }

    @Test
    @DisplayName("a blank owner becomes the calling person")
    void blankBecomesCaller() {
        signInUser("oid-1");
        assertThat(RecordOwner.ownerOrCaller(null)).isEqualTo("oid-1");
        assertThat(RecordOwner.ownerOrCaller("  ")).isEqualTo("oid-1");
    }

    @Test
    @DisplayName("an owner the request names is kept")
    void explicitOwnerKept() {
        signInUser("oid-1");
        assertThat(RecordOwner.ownerOrCaller("someone-else")).isEqualTo("someone-else");
    }

    @Test
    @DisplayName("a service caller or no caller leaves the owner empty")
    void serviceOrNoCaller() {
        assertThat(RecordOwner.ownerOrCaller(null)).isNull();
        Jwt app = Jwt.withTokenValue("t").header("alg", "none").subject("svc").claim("azp", "worker")
                .claim("idtyp", "app").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(app, java.util.List.of()));
        assertThat(RecordOwner.ownerOrCaller(null)).isNull();
    }
}
