package com.opencrm.gateway.routes;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.webflux.autoconfigure.WebFluxAutoConfiguration;
import org.springframework.boot.webflux.autoconfigure.error.ErrorWebFluxAutoConfiguration;
import org.springframework.cloud.gateway.config.GatewayAutoConfiguration;
import org.springframework.cloud.gateway.handler.predicate.PredicateDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Flux;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-299 (BC-00-01) AC2: a request to an unregistered API version gets 404 with a versioning hint, and only when
 * nothing else handled it. Runs the real gateway route handler mapping beside the hint, so a hint that shadowed
 * the {@code /api/v1} routes would fail here.
 */
@Tag("unit")
class UnregisteredApiVersionHandlerTest {

    @Test
    void unregisteredVersionGets404WithHintWhileV1StillRoutes() throws Exception {
        HttpServer pricing = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        pricing.createContext("/", exchange -> {
            byte[] bytes = ("pricing:" + exchange.getRequestURI().getPath()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        pricing.start();
        try {
            RouteDefinition route = new RouteDefinition();
            route.setId("pricing-service");
            route.setUri(URI.create("http://127.0.0.1:" + pricing.getAddress().getPort()));
            route.setPredicates(java.util.List.of(new PredicateDefinition("Path=/api/v1/pricing/**")));
            new ReactiveWebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(SslAutoConfiguration.class, WebFluxAutoConfiguration.class,
                            ErrorWebFluxAutoConfiguration.class, GatewayAutoConfiguration.class))
                    .withUserConfiguration(UnregisteredApiVersionHandler.class)
                    .withBean("syntheticRoutes", RouteDefinitionLocator.class, () -> () -> Flux.just(route))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var gateway = reactor.netty.http.server.HttpServer.create().host("127.0.0.1").port(0)
                                .handle(new ReactorHttpHandlerAdapter(WebHttpHandlerBuilder.applicationContext(context).build()))
                                .bindNow();
                        try {
                            WebTestClient client = WebTestClient.bindToServer()
                                    .baseUrl("http://127.0.0.1:" + gateway.port())
                                    .responseTimeout(Duration.ofSeconds(10)).build();

                            client.get().uri("/api/v1/pricing/quotes/42").exchange()
                                    .expectStatus().isOk()
                                    .expectBody(String.class).isEqualTo("pricing:/api/v1/pricing/quotes/42");

                            client.get().uri("/api/v2/pricing/quotes/42").exchange()
                                    .expectStatus().isNotFound()
                                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                                    .expectBody()
                                    .jsonPath("$.error").isEqualTo("API_VERSION_NOT_FOUND")
                                    .jsonPath("$.requestedVersion").isEqualTo("v2")
                                    .jsonPath("$.supportedVersions[0]").isEqualTo("v1")
                                    .jsonPath("$.supportedVersions.length()").isEqualTo(1)
                                    .jsonPath("$.hint").value(hint -> assertThat((String) hint)
                                            .contains("/api/v1/pricing/quotes/42"));

                            client.post().uri("/api/v0/quotes").exchange()
                                    .expectStatus().isNotFound()
                                    .expectBody().jsonPath("$.requestedVersion").isEqualTo("v0");

                            // An unmapped v1 path and a non-API path stay plain 404s, without a version hint.
                            client.get().uri("/api/v1/unmapped").exchange()
                                    .expectStatus().isNotFound()
                                    .expectBody().jsonPath("$.error").value(e -> assertThat(e).isNotEqualTo("API_VERSION_NOT_FOUND"));
                            client.get().uri("/v2/pricing").exchange()
                                    .expectStatus().isNotFound()
                                    .expectBody().jsonPath("$.error").value(e -> assertThat(e).isNotEqualTo("API_VERSION_NOT_FOUND"));
                        } finally {
                            gateway.disposeNow();
                        }
                    });
        } finally {
            pricing.stop(0);
        }
    }
}
