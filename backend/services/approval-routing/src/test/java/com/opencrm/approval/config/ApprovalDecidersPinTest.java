package com.opencrm.approval.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import com.opencrm.security.web.OpenCrmSecurityProperties.SecurityMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-1036 (C-4): the amendment decider allowlist is pinned to one caller, the quote-service BFF. It names at
 * most one client id; a second id is a misconfiguration that refuses to start instead of widening who may decide.
 * An empty allowlist admits nobody in jwt mode.
 */
@Tag("unit")
@DisplayName("DRG-1036 ApprovalDeciders: allowlist pinned to a single client id (quote-service), fail closed")
class ApprovalDecidersPinTest {

    private static final String INTERNAL = EntraRoleAuthorities.authorityFor("Internal.Invoke");

    private static ApprovalDeciderProperties allowlist(String... ids) {
        ApprovalDeciderProperties properties = new ApprovalDeciderProperties();
        properties.setClientIds(List.of(ids));
        return properties;
    }

    private static OpenCrmSecurityProperties jwtMode() {
        OpenCrmSecurityProperties properties = new OpenCrmSecurityProperties();
        properties.setMode(SecurityMode.JWT);
        return properties;
    }

    private static ApprovalDeciders deciders(String... ids) {
        return new ApprovalDeciders(allowlist(ids), jwtMode(), new MockEnvironment());
    }

    private static JwtAuthenticationToken service(String clientId, String... authorities) {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "none")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .subject("sp-" + clientId)
                .claim("azp", clientId)
                .claim("idtyp", "app")
                .claim("tid", "tenant-1")
                .build();
        return new JwtAuthenticationToken(jwt,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }

    private static JwtAuthenticationToken user(String... authorities) {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "none")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .subject("alice")
                .claim("oid", "11111111-1111-4111-8111-111111111111")
                .claim("azp", "quote-service")
                .claim("scp", "access_as_user")
                .claim("tid", "tenant-1")
                .build();
        return new JwtAuthenticationToken(jwt,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    @DisplayName("a second, different client id on the decider allowlist refuses to start (pinned to quote-service)")
    void moreThanOneDeciderClientIdRefusesToStart() {
        assertThatThrownBy(() -> deciders("quote-service", "pricing-service"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("opencrm.approvals.deciders.client-ids");
        assertThatThrownBy(() -> deciders("quote-service", " ", "contract-asset-management"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("the same client id repeated (any case, blanks ignored) is still one pinned decider")
    void repeatedSameIdIsOneDecider() {
        ApprovalDeciders deciders = deciders("quote-service", "QUOTE-SERVICE ", "");
        assertThat(deciders.permits(service("quote-service", INTERNAL))).isTrue();
        assertThat(deciders.permits(service("pricing-service", INTERNAL))).isFalse();
    }

    @Test
    @DisplayName("empty allowlist (the default) denies every caller, including quote-service")
    void emptyAllowlistFailsClosed() {
        ApprovalDeciders deciders = deciders();
        assertThat(deciders.permits(service("quote-service", INTERNAL))).isFalse();
        assertThat(deciders.permits(null)).isFalse();
        assertThat(new ApprovalDeciders(new ApprovalDeciderProperties(), jwtMode(), new MockEnvironment())
                .permits(service("quote-service", INTERNAL))).isFalse();
    }

    @Test
    @DisplayName("pinned to quote-service: only its app-only Internal.Invoke token passes; persons and other services do not")
    void onlyThePinnedServicePrincipalDecides() {
        ApprovalDeciders deciders = deciders("quote-service");
        assertThat(deciders.permits(service("quote-service", INTERNAL))).isTrue();
        assertThat(deciders.permits(service("quote-service"))).isFalse();
        assertThat(deciders.permits(service("pricing-service", INTERNAL))).isFalse();
        assertThat(deciders.permits(user(INTERNAL, EntraRoleAuthorities.authorityFor("SalesVP")))).isFalse();
    }
}
