package com.opencrm.ai.config;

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
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-964: the AI run ledger, usage totals and the agent and orchestration invoke and stream routes were open to any
 * authenticated token. Runs the real chain in {@code jwt} mode with signed tokens; a catch-all probe answers 200, so
 * every status comes from the chain alone. Access control is by role only: no account or owner scoping.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AiRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("ai-service routes: role checks outside dev")
class AiRoleSecurityTest {

    private record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Route r(HttpMethod method, String path) {
        return new Route(method, path);
    }

    private static final String RUN = "/api/v1/ai/runs/00000000-0000-4000-8000-000000000001";

    /** Run ledger: administration and service identities only. */
    private static final List<Route> LEDGER = List.of(
            r(HttpMethod.POST, "/api/v1/ai/runs"),
            r(HttpMethod.GET, RUN),
            r(HttpMethod.POST, RUN + "/complete"),
            r(HttpMethod.POST, RUN + "/fail"),
            r(HttpMethod.POST, RUN + "/actions"),
            r(HttpMethod.GET, RUN + "/actions"),
            r(HttpMethod.POST, RUN + "/audit-events"),
            r(HttpMethod.GET, RUN + "/audit-events"));

    private static final List<Route> USAGE = List.of(r(HttpMethod.GET, "/api/v1/ai/usage"));

    /** Invoke and stream: commercial roles. */
    private static final List<Route> INVOKE = List.of(
            r(HttpMethod.POST, "/api/v1/ai/agents/deal-strategist/invoke"),
            r(HttpMethod.POST, "/api/v1/ai/agents/deal-strategist/stream"),
            r(HttpMethod.POST, "/api/v1/ai/orchestrations/deal-desk/invoke"),
            r(HttpMethod.POST, "/api/v1/ai/orchestrations/deal-desk/stream"));

    /** Deliberately left authenticated-only: listings, and selling-profile (checks its own admin role in code). */
    private static final List<Route> OPEN = List.of(
            r(HttpMethod.GET, "/api/v1/ai/agents"),
            r(HttpMethod.GET, "/api/v1/ai/orchestrations"),
            r(HttpMethod.GET, "/api/v1/ai/selling-profile"),
            r(HttpMethod.PUT, "/api/v1/ai/selling-profile"),
            r(HttpMethod.POST, "/api/v1/ai/selling-profile/ingest-url"));

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] USAGE_ROLES = {"DealDesk", "SalesVP", "CFO", "Admin"};

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.ai", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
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

    private int call(Route route, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(route.method(), route.path());
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private void expect(List<Route> routes, String bearer, int expected, String who) throws Exception {
        for (Route route : routes) {
            assertEquals(expected, call(route, bearer), who + " on " + route);
        }
    }

    private static List<Route> gated() {
        return Stream.of(LEDGER, USAGE, INVOKE).flatMap(List::stream).toList();
    }

    @Test
    @DisplayName("anonymous is 401 on every route")
    void anonymous() throws Exception {
        expect(gated(), null, 401, "anonymous");
    }

    @Test
    @DisplayName("a token with no app role is 403 on every gated route")
    void noRole() throws Exception {
        expect(gated(), TestTokens.user("bob").bearer(), 403, "no role");
    }

    @Test
    @DisplayName("ledger: CPQ.User and approval tiers are refused; Admin and a service token pass")
    void ledger() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(LEDGER, TestTokens.user("bob", role).bearer(), 403, role);
        }
        expect(LEDGER, TestTokens.user("alice", "Admin").bearer(), 200, "Admin");
        expect(LEDGER, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 200, "service");
    }

    @Test
    @DisplayName("usage: CPQ.User is refused; approval tiers, Admin and a service token pass")
    void usage() throws Exception {
        expect(USAGE, TestTokens.user("bob", "CPQ.User").bearer(), 403, "CPQ.User");
        for (String role : USAGE_ROLES) {
            expect(USAGE, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(USAGE, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 200, "service");
    }

    @Test
    @DisplayName("invoke and stream: every commercial role passes; a no-role token and a service token do not")
    void invoke() throws Exception {
        for (String role : COMMERCIAL) {
            expect(INVOKE, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(INVOKE, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    @DisplayName("another tenant's token with no role is refused; tid never grants a role")
    void foreignTenantNoRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        expect(gated(), other, 403, "other tenant");
    }

    @Test
    @DisplayName("routes deliberately left open need only authentication, and anonymous is still 401")
    void otherRoutesUnchanged() throws Exception {
        expect(OPEN, TestTokens.user("bob").bearer(), 200, "authenticated");
        expect(OPEN, null, 401, "anonymous");
    }

    @Test
    @DisplayName("method variants and trailing slashes of gated paths are not admitted without a role")
    void variants() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String path : List.of("/api/v1/ai/runs", "/api/v1/ai/runs/", RUN, RUN + "/actions", "/api/v1/ai/usage",
                "/api/v1/ai/usage/", "/api/v1/ai/agents/a/invoke", "/api/v1/ai/agents/a/invoke/",
                "/api/v1/ai/orchestrations/w/stream")) {
            for (HttpMethod method : List.of(HttpMethod.HEAD, HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.POST)) {
                assertEquals(403, call(r(method, path), noRole), "no role on " + method + " " + path);
            }
        }
    }

    /** Every {@code /api/v1/**} route of the real controllers, discovered from their mapping annotations. */
    private static List<Route> discoveredRoutes() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Route> routes = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.opencrm.ai")) {
            Class<?> type;
            try {
                type = Class.forName(bd.getBeanClassName());
            } catch (ClassNotFoundException ex) {
                throw new IllegalStateException(ex);
            }
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            String[] prefixes = base == null || base.path().length == 0 ? new String[]{""} : base.path();
            for (Method method : type.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                String[] suffixes = mapping.path().length == 0 ? new String[]{""} : mapping.path();
                var verbs = mapping.method().length == 0
                        ? List.of(HttpMethod.GET)
                        : java.util.Arrays.stream(mapping.method()).map(m -> HttpMethod.valueOf(m.name())).toList();
                for (String prefix : prefixes) {
                    for (String suffix : suffixes) {
                        String path = (prefix + suffix).replaceAll("\\{[^}]+}", "1");
                        for (HttpMethod verb : verbs) {
                            if (path.startsWith("/api/v1/")) {
                                routes.add(r(verb, path));
                            }
                        }
                    }
                }
            }
        }
        return routes;
    }

    @Test
    @DisplayName("fitness: every /api/v1/ai route has an explicit role rule or is on the deliberate open list")
    void everyRouteHasARule() throws Exception {
        List<Route> routes = discoveredRoutes();
        assertTrue(routes.size() >= 15, "route discovery found " + routes.size());
        Set<String> open = new HashSet<>();
        OPEN.forEach(o -> open.add(o.toString()));
        String noRole = TestTokens.user("bob").bearer();
        List<String> unguarded = new ArrayList<>();
        for (Route route : routes) {
            if (call(route, noRole) == 200 && !open.contains(route.toString())) {
                unguarded.add(route.toString());
            }
        }
        assertEquals(List.of(), unguarded, "routes with no role rule");
    }
}
