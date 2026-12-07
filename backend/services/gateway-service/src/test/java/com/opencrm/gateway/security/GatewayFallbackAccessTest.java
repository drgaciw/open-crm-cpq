package com.opencrm.gateway.security;

import com.opencrm.gateway.config.SecurityConfig;
import com.opencrm.gateway.controller.FallbackController;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmJwtDecoders;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.reactive.config.EnableWebFlux;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-990: the {@code /fallback/**} routes on the real gateway security chain ({@code jwt} mode, BFF login on). The
 * DRG-953 AC-1 inventory records them as AUTH: an anonymous caller is refused, any signed-in caller reaches the
 * handler. The cases are derived from {@link FallbackController}'s own mappings, so a new fallback is covered without
 * editing this test.
 */
@Tag("unit")
@DisplayName("DRG-990: /fallback/** needs a signed-in caller (real gateway security chain)")
class GatewayFallbackAccessTest {

    private static final String BASE = FallbackController.class.getAnnotation(RequestMapping.class).value()[0];

    /** Any value: the double-submit check only compares the cookie with the header. */
    private static final String CSRF_TOKEN = "drg-990-csrf-token";

    /** One fallback mapping: the concrete path to call, its HTTP methods, and what the handler answers. */
    record Fallback(String path, List<HttpMethod> methods, HttpStatus handlerStatus) {
        @Override
        public String toString() {
            return path;
        }
    }

    /** Every handler method of the controller; {@code /**} patterns get a concrete sample path. */
    static Stream<Fallback> fallbacks() {
        return Arrays.stream(FallbackController.class.getDeclaredMethods())
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
                .sorted(Comparator.comparing(Method::getName))
                .flatMap(method -> {
                    RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                    List<HttpMethod> methods = Arrays.stream(mapping.method()).map(RequestMethod::asHttpMethod).toList();
                    return Arrays.stream(mapping.path()).map(pattern -> {
                        String path = BASE + pattern.replace("/**", "/sample/path");
                        HttpStatus expected = pattern.startsWith("/erp/")
                                ? HttpStatus.NOT_IMPLEMENTED : HttpStatus.SERVICE_UNAVAILABLE;
                        return new Fallback(path, methods, expected);
                    });
                });
    }

    /**
     * Deliberately neither {@code @Configuration} nor {@code @RestController}: the whole-application tests scan
     * {@code com.opencrm.gateway}, and test types must not leak into that scan.
     */
    @EnableWebFlux
    static class TestKey {
        /** The bearer lane's decoder with the test key and the production validation rules. */
        @Bean
        ReactiveJwtDecoder testKeyDecoder(OpenCrmSecurityProperties properties) {
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withPublicKey(TestTokens.publicKey()).build();
            decoder.setJwtValidator(OpenCrmJwtDecoders.validator(properties.getJwt()));
            return decoder;
        }
    }

    private static void run(Consumer<WebTestClient> test) {
        new ReactiveWebApplicationContextRunner()
                .withUserConfiguration(TestKey.class, SecurityConfig.class, GatewayLoginConfiguration.class,
                        GatewaySessionConfiguration.class)
                .withBean(FallbackController.class)
                .withPropertyValues("opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                        "opencrm.gateway.login.client-id=gateway-client",
                        "opencrm.gateway.login.client-secret=local-test-secret")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    test.accept(WebTestClient.bindToApplicationContext(context).build());
                });
    }

    @Test
    @DisplayName("the cases cover the twelve service fallbacks and the ERP stub")
    void casesCoverEveryFallback() {
        List<Fallback> all = fallbacks().toList();
        assertThat(all).extracting(Fallback::path).contains("/fallback/crm", "/fallback/contract",
                "/fallback/erp/sample/path");
        assertThat(all).filteredOn(f -> f.handlerStatus() == HttpStatus.SERVICE_UNAVAILABLE).hasSize(12);
        assertThat(all).filteredOn(f -> f.handlerStatus() == HttpStatus.NOT_IMPLEMENTED).hasSize(1);
        assertThat(all).allSatisfy(f -> assertThat(f.methods()).isNotEmpty());
    }

    @ParameterizedTest(name = "anonymous {0}: GET 401 with the login hint; state changes 403 (CSRF), 401 with a CSRF pair")
    @MethodSource("fallbacks")
    void anonymousIsRefused(Fallback fallback) {
        run(client -> {
            for (HttpMethod method : fallback.methods()) {
                WebTestClient.ResponseSpec response = client.method(method).uri(fallback.path())
                        .accept(MediaType.APPLICATION_JSON).exchange();
                if (method == HttpMethod.GET) {
                    response.expectStatus().isUnauthorized()
                            .expectHeader().valueEquals(GatewayAuthenticationEntryPoint.LOGIN_HINT_HEADER,
                                    "/oauth2/authorization/entra");
                } else {
                    // No bearer token, so ADR-004 CSRF applies first: refused with 403 before authentication.
                    response.expectStatus().isForbidden();
                    // With a valid CSRF pair the request gets past CSRF and the authorization rule refuses it: 401.
                    client.method(method).uri(fallback.path()).accept(MediaType.APPLICATION_JSON)
                            .cookie("XSRF-TOKEN", CSRF_TOKEN).header("X-XSRF-TOKEN", CSRF_TOKEN).exchange()
                            .expectStatus().isUnauthorized();
                }
            }
        });
    }

    @ParameterizedTest(name = "signed-in {0}: every mapped method reaches the handler")
    @MethodSource("fallbacks")
    void signedInReachesHandler(Fallback fallback) {
        // No app role at all: the rule is "authenticated", not a role.
        String bearer = TestTokens.user("alice").bearer();
        run(client -> {
            for (HttpMethod method : fallback.methods()) {
                client.method(method).uri(fallback.path()).header(HttpHeaders.AUTHORIZATION, bearer)
                        .accept(MediaType.APPLICATION_JSON).exchange()
                        .expectStatus().isEqualTo(fallback.handlerStatus())
                        .expectBody().jsonPath("$.success").isEqualTo(false);
            }
        });
    }
}
