package com.opencrm.gateway.routes;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-980 route-drift guard. The gateway must not forward an approval submit to approval-routing: those routes take
 * only quote-service's service token. The first route that matches {@code POST} on either submit path, in both route
 * blocks and under both prefixes, must be the one that answers 404 without proxying. Reads and decisions still reach
 * approval-routing.
 */
@Tag("unit")
@Tag("contract")
class ApprovalSubmitRouteTest {

    private static final List<String> SUBMIT_PATHS = List.of(
            "/api/v1/approvals", "/api/v1/approvals/",
            "/api/v1/approvals/matrix-submissions", "/api/v1/approvals/matrix-submissions/",
            "/api/v1/cpq/approvals", "/api/v1/cpq/approvals/",
            "/api/v1/cpq/approvals/matrix-submissions", "/api/v1/cpq/approvals/matrix-submissions/");

    private static final List<String> STILL_PROXIED = List.of(
            "/api/v1/approvals/9001", "/api/v1/approvals/pending", "/api/v1/approvals/inbox",
            "/api/v1/approvals/9001/approve", "/api/v1/approvals/9001/reject", "/api/v1/approvals/quote/42",
            "/api/v1/cpq/approvals/9001/approve");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void postSubmitIsAnsweredByTheGatewayAndNeverProxied(boolean dev) throws Exception {
        List<RouteDefinition> routes = routes(dev);
        for (String path : SUBMIT_PATHS) {
            RouteDefinition first = firstMatching(routes, HttpMethod.POST, path);
            assertTrue(first.getUri().toString().startsWith("no:"),
                    "POST " + path + " must not be proxied, but first matches " + first.getId() + " -> " + first.getUri());
            assertTrue(first.getFilters().stream().anyMatch(f -> f.getName().equals("SetStatus")
                    && f.getArgs().containsValue("404")), first.getId() + " must answer 404");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readsAndDecisionsStillReachApprovalRouting(boolean dev) throws Exception {
        List<RouteDefinition> routes = routes(dev);
        for (String path : STILL_PROXIED) {
            for (HttpMethod method : List.of(HttpMethod.GET, HttpMethod.POST)) {
                RouteDefinition first = firstMatching(routes, method, path);
                assertFalse(first.getUri().toString().startsWith("no:"), method + " " + path + " must stay proxied");
            }
        }
        for (String path : List.of("/api/v1/approvals", "/api/v1/approvals/matrix-submissions")) {
            assertFalse(firstMatching(routes, HttpMethod.GET, path).getUri().toString().startsWith("no:"),
                    "GET " + path + " stays proxied");
        }
    }

    private static RouteDefinition firstMatching(List<RouteDefinition> routes, HttpMethod method, String path) {
        PathContainer container = PathContainer.parsePath(path);
        for (RouteDefinition route : routes) {
            boolean methodOk = route.getPredicates().stream()
                    .filter(p -> p.getName().equals("Method"))
                    .allMatch(p -> p.getArgs().values().stream().anyMatch(v -> v.equalsIgnoreCase(method.name())));
            boolean pathOk = route.getPredicates().stream().filter(p -> p.getName().equals("Path"))
                    .anyMatch(p -> p.getArgs().values().stream()
                            .flatMap(v -> List.of(v.split(",")).stream())
                            .anyMatch(pattern -> new PathPatternParser().parse(pattern.trim()).matches(container)));
            boolean hasPath = route.getPredicates().stream().anyMatch(p -> p.getName().equals("Path"));
            if (methodOk && pathOk && hasPath) {
                return route;
            }
        }
        throw new AssertionError("No gateway route matches " + method + " " + path);
    }

    private List<RouteDefinition> routes(boolean dev) throws Exception {
        var sources = new YamlPropertySourceLoader().load("gateway",
                new FileSystemResource("src/main/resources/application.yml"));
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(sources.get(dev ? 1 : 0));
        List<RouteDefinition> bound = new ArrayList<>(Binder.get(environment).bind(
                "spring.cloud.gateway.server.webflux.routes", Bindable.listOf(RouteDefinition.class))
                .orElseThrow(() -> new AssertionError("Missing gateway routes")));
        return bound;
    }
}
