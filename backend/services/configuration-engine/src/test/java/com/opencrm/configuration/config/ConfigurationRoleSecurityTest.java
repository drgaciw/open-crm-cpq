package com.opencrm.configuration.config;

import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-427: ApplyDefaults is limited to the commercial roles. Runs the real chain with signed tokens; a catch-all probe
 * answers 200, so every status comes from the chain alone (a role-less caller is 403, not a swallowed 500). Roles
 * only: another tenant's {@code tid} never stands in for a role. Other session routes are unchanged.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConfigurationRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("configuration-engine ApplyDefaults: role check outside dev")
class ConfigurationRoleSecurityTest {

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ConfigurationRoleSecurityConfiguration.class})
    static class ProbeApp {
        @Bean
        RouterFunction<ServerResponse> catchAllProbe() {
            return RouterFunctions.route(RequestPredicates.all(), request -> ServerResponse.ok().body("ok"));
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private int call(HttpMethod method, String path, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(method, path);
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private static List<ConfigurationRouteRules.Route> routes(ConfigurationRouteRules.Rule rule) {
        return ConfigurationRouteRules.ROUTES.stream().filter(r -> r.rule() == rule).toList();
    }

    private int call(ConfigurationRouteRules.Route route, String bearer) throws Exception {
        return call(route.method(), route.url(), bearer);
    }

    @Test
    @DisplayName("anonymous is 401 on every route")
    void anonymous() throws Exception {
        for (var route : ConfigurationRouteRules.ROUTES) {
            assertEquals(401, call(route, null), route.key());
        }
    }

    @Test
    @DisplayName("a token with no app role is 403 on every gated route, also from another tenant (tid is no role)")
    void noRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        for (var route : routes(ConfigurationRouteRules.Rule.ROLE)) {
            assertEquals(403, call(route, TestTokens.user("bob").bearer()), route.key());
            assertEquals(403, call(route, other), route.key());
        }
    }

    @Test
    @DisplayName("Admin only and service tokens (Internal.Invoke) are 403 on every gated route")
    void adminAndServiceTokensAreRefused() throws Exception {
        for (var route : routes(ConfigurationRouteRules.Rule.ROLE)) {
            assertEquals(403, call(route, TestTokens.user("bob", "Admin").bearer()), route.key());
            assertEquals(403, call(route, TestTokens.service("quote-service", "Internal.Invoke").bearer()),
                    route.key());
        }
    }

    @Test
    @DisplayName("each of CPQ.User, DealDesk, SalesVP and CFO passes every gated route")
    void commercialRolesPass() throws Exception {
        for (String role : ConfigurationRoleSecurityConfiguration.ROLES) {
            for (var route : routes(ConfigurationRouteRules.Rule.ROLE)) {
                assertEquals(200, call(route, TestTokens.user("bob", role).bearer()), role + " " + route.key());
            }
        }
    }

    @Test
    @DisplayName("reads and stateless evaluate keep their rule: authentication only")
    void readsAndEvaluateUnchanged() throws Exception {
        String roleless = TestTokens.user("bob").bearer();
        for (var route : ConfigurationRouteRules.ROUTES) {
            if (route.rule() != ConfigurationRouteRules.Rule.ROLE) {
                assertEquals(200, call(route, roleless), route.key());
            }
        }
    }

    @Test
    @DisplayName("fails closed: a verb or path with no listed route under the session base needs a role")
    void unlistedVerbsAndPathsNeedARole() throws Exception {
        String roleless = TestTokens.user("bob").bearer();
        String role = TestTokens.user("bob", "CPQ.User").bearer();
        for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            assertEquals(403, call(method, "/api/v1/configurations/7", roleless), method.name());
            assertEquals(200, call(method, "/api/v1/configurations/7", role), method.name());
        }
        assertEquals(403, call(HttpMethod.POST, "/api/v1/configurations/7/some-new-action", roleless));
    }
}
