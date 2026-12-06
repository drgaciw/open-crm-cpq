package com.opencrm.configuration.config;

import org.springframework.http.HttpMethod;

import java.util.List;

/**
 * DRG-973: the single expected-rule table for every {@code /api/v1/configurations/**} route. The drift guard
 * ({@code ConfigurationRouteDriftTest}) proves it matches the controllers' real mappings; the chain test
 * ({@code ConfigurationRoleSecurityTest}) proves the real filter chain enforces it. A new route fails the first until
 * it is listed here, and listing it forces the second to check it.
 */
final class ConfigurationRouteRules {

    enum Rule {
        /** Reads: any authenticated caller (the rule before DRG-973). */
        READ,
        /** Changes: CPQ.User, DealDesk, SalesVP or CFO. */
        ROLE,
        /** Stateless evaluate: not a session route, rule unchanged (authenticated). */
        OPEN
    }

    record Route(HttpMethod method, String pattern, Rule rule) {
        String url() {
            return pattern.replace("{id}", "7").replace("{optionKey}", "color");
        }

        String key() {
            return method + " " + pattern;
        }
    }

    static final String BASE = "/api/v1/configurations";

    static final List<Route> ROUTES = List.of(
            new Route(HttpMethod.GET, BASE, Rule.READ),
            new Route(HttpMethod.GET, BASE + "/compare", Rule.READ),
            new Route(HttpMethod.GET, BASE + "/{id}", Rule.READ),
            new Route(HttpMethod.POST, BASE, Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/reconfigure", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/selections", Rule.ROLE),
            new Route(HttpMethod.DELETE, BASE + "/{id}/selections/{optionKey}", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/defaults", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/validate", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/complete", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/freeze", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/{id}/cancel", Rule.ROLE),
            new Route(HttpMethod.POST, BASE + "/evaluate", Rule.OPEN));

    private ConfigurationRouteRules() {
    }
}
