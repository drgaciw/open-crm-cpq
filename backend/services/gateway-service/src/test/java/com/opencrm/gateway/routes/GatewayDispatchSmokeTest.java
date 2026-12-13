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
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Flux;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

/** Real Gateway predicate/rewrite/Netty forwarding with synthetic upstreams on ephemeral loopback ports. */
@Tag("unit")
class GatewayDispatchSmokeTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void configuredRoutesDispatchToDistinctUpstreamsAndKeepApprovalHistoryAtQuoteBff(boolean dev) throws Exception {
        HttpServer ai = upstream("ai"), documents = upstream("documents"), quote = upstream("quote"), contract = upstream("contract");
        HttpServer pricing = upstream("pricing"), configuration = upstream("configuration");
        try {
            var routes = configuredRoutes(dev, Map.of("ai-service", ai, "document-generation", documents,
                    "cpq-document-generation", documents, "quote-service", quote, "cpq-quote-service", quote,
                    "contract-asset-management", contract, "pricing-service", pricing, "cpq-pricing-service", pricing,
                    "configuration-validate", configuration, "cpq-configuration-validate", configuration));
            new ReactiveWebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(SslAutoConfiguration.class, WebFluxAutoConfiguration.class, GatewayAutoConfiguration.class))
                    .withBean("syntheticRoutes", RouteDefinitionLocator.class, () -> () -> Flux.fromIterable(routes))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var gateway = reactor.netty.http.server.HttpServer.create().host("127.0.0.1").port(0)
                                .handle(new ReactorHttpHandlerAdapter(WebHttpHandlerBuilder.applicationContext(context).build())).bindNow();
                        try {
                            WebTestClient client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + gateway.port())
                                    .responseTimeout(Duration.ofSeconds(10)).build();
                            get(client, "/api/v1/ai/agents", "ai:/api/v1/ai/agents");
                            get(client, "/api/v1/copilot/chat", "ai:/api/v1/copilot/chat");
                            get(client, "/api/v1/documents/jobs", "documents:/api/v1/documents/jobs");
                            get(client, "/api/v1/cpq/documents/jobs", "documents:/api/v1/documents/jobs");
                            get(client, "/api/v1/quotes/synthetic-quote/approvals/history", "quote:/api/v1/quotes/synthetic-quote/approvals/history");
                            get(client, "/api/v1/cpq/quotes/synthetic-quote/approvals/history", "quote:/api/v1/quotes/synthetic-quote/approvals/history");
                            get(client, "/api/v1/assets", "contract:/api/v1/assets");
                            get(client, "/api/v1/assets/42", "contract:/api/v1/assets/42");
                            get(client, "/api/v1/subscriptions/42", "contract:/api/v1/subscriptions/42");
                            for (String prefix : List.of("/api/v1", "/api/v1/cpq")) {
                                String body = "{\"productIds\":[7,9]}";
                                client.post().uri(prefix + "/configuration/validate")
                                        .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
                                        .expectStatus().isOk()
                                        .expectBody(String.class).isEqualTo(
                                                "configuration:/api/v1/configurations/evaluate POST " + body);
                                client.get().uri(prefix + "/pricing-customers?search={query}&page=2&size=5&sort=name,desc", "a+b")
                                        .exchange().expectStatus().isOk().expectBody(String.class)
                                        .isEqualTo("pricing:/api/v1/pricing-customers?search=a%2Bb&page=2&size=5&sort=name,desc");
                                for (int status : List.of(400, 401, 403, 404, 409, 422, 429, 500, 503)) {
                                    client.post().uri(prefix + "/pricing/execute")
                                            .header("X-Fixture-Status", String.valueOf(status))
                                            .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                                            .expectStatus().isEqualTo(status)
                                            .expectBody()
                                            .jsonPath("$.success").isEqualTo(false)
                                            .jsonPath("$.errorCode").isEqualTo("FIXTURE_" + status);
                                }
                            }
                            client.get().uri("/api/v1/unmapped").exchange().expectStatus().isNotFound();
                        } finally { gateway.disposeNow(); }
                    });
        } finally {
            for (HttpServer server : List.of(ai, documents, quote, contract, pricing, configuration)) {
                server.stop(0);
            }
        }
    }

    private List<RouteDefinition> configuredRoutes(boolean dev, Map<String, HttpServer> upstreams) throws Exception {
        var sources = new YamlPropertySourceLoader().load("gateway", new FileSystemResource("src/main/resources/application.yml"));
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(sources.get(dev ? 1 : 0));
        var all = Binder.get(environment).bind("spring.cloud.gateway.server.webflux.routes", Bindable.listOf(RouteDefinition.class)).get();
        var routes = all.stream().filter(r -> upstreams.containsKey(r.getId())).toList();
        assertThat(routes).extracting(RouteDefinition::getId).containsExactlyInAnyOrderElementsOf(upstreams.keySet());
        for (RouteDefinition route : routes) {
            route.setUri(URI.create("http://127.0.0.1:" + upstreams.get(route.getId()).getAddress().getPort()));
            // The fixture isolates routing: Redis/auth/circuit breaker behavior has dedicated tests.
            route.setFilters(route.getFilters().stream().filter(f -> !f.getName().equals("CircuitBreaker")).toList());
        }
        return routes;
    }

    private HttpServer upstream(String name) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String request = name + ":" + exchange.getRequestURI().toASCIIString();
            if ("POST".equals(exchange.getRequestMethod())) {
                request += " POST " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            }
            String error = exchange.getRequestHeaders().getFirst("X-Fixture-Status");
            int status = error == null ? 200 : Integer.parseInt(error);
            String response = error == null ? request : "{\"success\":false,\"errorCode\":\"FIXTURE_" + status + "\"}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", error == null ? "text/plain" : "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        return server;
    }

    private void get(WebTestClient client, String path, String body) {
        client.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class).isEqualTo(body);
    }
}
