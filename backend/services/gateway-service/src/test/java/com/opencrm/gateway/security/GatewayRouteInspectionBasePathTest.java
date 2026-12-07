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

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-966: the gate follows a custom actuator base path. */
@Tag("unit")
@DisplayName("DRG-966: route inspection stays Admin only under a custom actuator base path")
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER, "management.endpoints.web.base-path=/ops",
                "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1"})
@Import(GatewayRouteInspectionBasePathTest.StubTokens.class)
class GatewayRouteInspectionBasePathTest {

    static class StubTokens {
        @Bean
        @Primary
        ReactiveJwtDecoder stubDecoder() {
            return token -> {
                if (!List.of("admin", "user").contains(token)) {
                    return Mono.error(new BadJwtException("unknown test token"));
                }
                return Mono.just(Jwt.withTokenValue(token).header("alg", "none").subject("tester")
                        .issuedAt(Instant.now().minusSeconds(5)).expiresAt(Instant.now().plusSeconds(300))
                        .claim("roles", List.of("admin".equals(token) ? "Admin" : "CPQ.User")).build());
            };
        }
    }

    @LocalServerPort
    private int port;

    private int status(String path, String token) {
        WebTestClient.RequestHeadersSpec<?> request = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port).build().get().uri(path);
        if (token != null) {
            request = request.header("Authorization", "Bearer " + token);
        }
        return request.exchange().returnResult(String.class).getStatus().value();
    }

    @Test
    @DisplayName("under /ops: Admin 200, non-Admin 403, anonymous 401")
    void gateFollowsBasePath() {
        assertThat(status("/ops/gateway/routes", "admin")).isEqualTo(200);
        assertThat(status("/ops/gateway/routes", "user")).isEqualTo(403);
        assertThat(status("/ops/gateway/routes", null)).isEqualTo(401);
    }
}
