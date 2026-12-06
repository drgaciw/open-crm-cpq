package com.opencrm.gateway.security;

import com.opencrm.gateway.GatewayApplication;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-966 on the whole application: the route inspection endpoint is Admin only. Tokens come from a stub decoder, so
 * the roles claim can take any shape; the real decoder's checks are covered elsewhere.
 */
@Tag("unit")
@DisplayName("DRG-966: route inspection needs the Admin role (whole application)")
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1"})
@Import(GatewayRouteInspectionTest.StubTokens.class)
class GatewayRouteInspectionTest {

    /** The token value is the case name; the claims are looked up from it. */
    static class StubTokens {
        static final Map<String, Object> ROLES = new HashMap<>();

        static {
            ROLES.put("admin", List.of("Admin"));
            ROLES.put("admin-among-others", List.of("CPQ.User", "Admin"));
            ROLES.put("admin-as-string", "Admin");
            ROLES.put("user", List.of("CPQ.User"));
            ROLES.put("empty-array", List.of());
            ROLES.put("empty-string", "");
            ROLES.put("blank-entries", List.of("", "  "));
            ROLES.put("unknown", List.of("Superuser", "Administrator", "Admin.Read"));
            ROLES.put("lowercase", List.of("admin"));
            ROLES.put("uppercase", List.of("ADMIN"));
            ROLES.put("padded", List.of(" Admin "));
            ROLES.put("number", 1);
            ROLES.put("nested", List.of(List.of("Admin")));
        }

        @Bean
        @Primary
        ReactiveJwtDecoder stubDecoder() {
            return token -> {
                if (!ROLES.containsKey(token) && !"none".equals(token)) {
                    return Mono.error(new BadJwtException("unknown test token"));
                }
                Jwt.Builder jwt = Jwt.withTokenValue(token).header("alg", "none").subject("tester")
                        .issuedAt(Instant.now().minusSeconds(5)).expiresAt(Instant.now().plusSeconds(300));
                if (ROLES.containsKey(token)) {
                    jwt.claim("roles", ROLES.get(token));
                }
                return Mono.just(jwt.build());
            };
        }
    }

    @LocalServerPort
    private int port;

    private int status(String path, String token) {
        WebTestClient.RequestHeadersSpec<?> request = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port).build().get().uri(URI.create("http://localhost:" + port + path));
        if (token != null) {
            request = request.header("Authorization", "Bearer " + token);
        }
        return request.exchange().returnResult(String.class).getStatus().value();
    }

    @Test
    @DisplayName("Admin reads the listing; anonymous gets 401; a signed-in non-Admin gets 403")
    void basicGate() {
        assertThat(status("/actuator/gateway/routes", "admin")).isEqualTo(200);
        assertThat(status("/actuator/gateway/routes", "admin-among-others")).isEqualTo(200);
        assertThat(status("/actuator/gateway/routes", null)).isEqualTo(401);
        assertThat(status("/actuator/gateway/routes", "user")).isEqualTo(403);
        assertThat(status("/actuator/gateway", "user")).isEqualTo(403);
        assertThat(status("/actuator/gateway/routes", "none")).isEqualTo(403);
    }

    @Test
    @DisplayName("roles claims that are empty, blank, unknown, wrongly typed or the wrong shape fail closed with 403")
    void oddRolesClaimsFailClosed() {
        for (String token : new String[] {"empty-array", "empty-string", "blank-entries", "unknown", "number",
                "nested"}) {
            assertThat(status("/actuator/gateway/routes", token)).as(token).isEqualTo(403);
        }
    }

    @Test
    @DisplayName("a single string role is read as one role: Admin as a string is Admin")
    void stringRole() {
        assertThat(status("/actuator/gateway/routes", "admin-as-string")).isEqualTo(200);
    }

    @Test
    @DisplayName("case and padding variants of Admin")
    void caseVariants() {
        Map<String, Integer> observed = new LinkedHashMap<>();
        for (String token : new String[] {"lowercase", "uppercase", "padded"}) {
            observed.put(token, status("/actuator/gateway/routes", token));
        }
        System.out.println("DRG966 case variants: " + observed);
        // The shared EntraRoleAuthorities mapping ignores case and padding, as in every other service.
        assertThat(observed).containsEntry("lowercase", 200).containsEntry("uppercase", 200)
                .containsEntry("padded", 200);
    }

    @Test
    @DisplayName("encoded and double-slash spellings never give a non-Admin a 2xx")
    void pathVariantsAreNeverServedToNonAdmin() {
        Map<String, String> observed = new LinkedHashMap<>();
        for (String path : new String[] {"/actuator//gateway/routes", "/actuator/gateway//routes",
                "//actuator/gateway/routes", "/actuator/%67ateway/routes", "/actuator/gateway/%72outes",
                "/actuator/gateway%2Froutes", "/actuator/gateway/routes/", "/actuator/gateway/routes%2F",
                "/actuator/gateway/./routes", "/actuator/x/../gateway/routes", "/actuator/gateway/routes;x=1",
                "/actuator/Gateway/routes", "/ACTUATOR/gateway/routes"}) {
            int user = status(path, "user");
            int anonymous = status(path, null);
            observed.put(path, "user=" + user + " anonymous=" + anonymous);
            assertThat(user / 100).as("user %s", path).isNotEqualTo(2);
            assertThat(anonymous / 100).as("anonymous %s", path).isNotEqualTo(2);
        }
        System.out.println("DRG966 path variants: " + observed);
    }
}
