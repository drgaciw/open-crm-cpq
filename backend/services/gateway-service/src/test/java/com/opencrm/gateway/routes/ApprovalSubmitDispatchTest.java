package com.opencrm.gateway.routes;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.webflux.autoconfigure.WebFluxAutoConfiguration;
import org.springframework.cloud.gateway.config.GatewayAutoConfiguration;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Flux;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-980: the real gateway route predicates and filters, with a synthetic approval-routing upstream. A POST to either
 * submit path answers 404 and the upstream is never called; reads and decisions are still proxied.
 */
@Tag("unit")
class ApprovalSubmitDispatchTest {

    private static final Set<String> ROUTE_IDS = Set.of("approval-submit-not-routed", "approval-routing", "cpq-approval-routing");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void submitIsNotProxiedButReadsAndDecisionsAre(boolean dev) throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer upstream = upstream(hits);
        try {
            var routes = routes(dev, upstream);
            new ReactiveWebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(SslAutoConfiguration.class, WebFluxAutoConfiguration.class,
                            GatewayAutoConfiguration.class))
                    .withBean("syntheticRoutes", RouteDefinitionLocator.class, () -> () -> Flux.fromIterable(routes))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var gateway = reactor.netty.http.server.HttpServer.create().host("127.0.0.1").port(0)
                                .handle(new ReactorHttpHandlerAdapter(WebHttpHandlerBuilder.applicationContext(context).build()))
                                .bindNow();
                        try {
                            WebTestClient client = WebTestClient.bindToServer()
                                    .baseUrl("http://127.0.0.1:" + gateway.port())
                                    .responseTimeout(Duration.ofSeconds(10)).build();
                            for (String path : List.of("/api/v1/approvals", "/api/v1/approvals/", "/api/v1/approvals/matrix-submissions/",
                                    "/api/v1/cpq/approvals/", "/api/v1/cpq/approvals/matrix-submissions/",
                                    "/api/v1/approvals/matrix-submissions", "/api/v1/cpq/approvals",
                                    "/api/v1/cpq/approvals/matrix-submissions")) {
                                client.post().uri(path).bodyValue("{}").exchange().expectStatus().isNotFound();
                            }
                            assertThat(hits.get()).as("a submit never reaches approval-routing").isZero();

                            client.get().uri("/api/v1/approvals/pending").exchange().expectStatus().isOk();
                            client.post().uri("/api/v1/approvals/9001/approve").bodyValue("{}").exchange()
                                    .expectStatus().isOk();
                            client.post().uri("/api/v1/cpq/approvals/9001/reject").bodyValue("{}").exchange()
                                    .expectStatus().isOk();
                            assertThat(hits.get()).as("reads and decisions still proxy").isEqualTo(3);
                        } finally {
                            gateway.disposeNow();
                        }
                    });
        } finally {
            upstream.stop(0);
        }
    }

    private List<RouteDefinition> routes(boolean dev, HttpServer upstream) throws Exception {
        var sources = new YamlPropertySourceLoader().load("gateway",
                new FileSystemResource("src/main/resources/application.yml"));
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(sources.get(dev ? 1 : 0));
        var all = Binder.get(environment).bind("spring.cloud.gateway.server.webflux.routes",
                Bindable.listOf(RouteDefinition.class)).get();
        var routes = all.stream().filter(r -> ROUTE_IDS.contains(r.getId())).toList();
        assertThat(routes).hasSize(3);
        for (RouteDefinition route : routes) {
            if (!route.getUri().toString().startsWith("no:")) {
                route.setUri(URI.create("http://127.0.0.1:" + upstream.getAddress().getPort()));
            }
            // The fixture isolates routing: circuit breaker behavior has its own tests.
            route.setFilters(route.getFilters().stream().filter(f -> !f.getName().equals("CircuitBreaker")).toList());
        }
        return routes;
    }

    private HttpServer upstream(AtomicInteger hits) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = ("approval:" + exchange.getRequestURI().getPath()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        return server;
    }
}
