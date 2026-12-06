package com.opencrm.approval.config;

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
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-960: commercial policy define and deprecate, evaluate, approval submit and reads, matrix routes, history,
 * comments, decisions and policy exceptions were open to any authenticated token at the chain. Runs the real chain in
 * {@code jwt} mode with signed tokens; a catch-all probe answers 200, so every status comes from the chain alone.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalRoutingRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("approval-routing routes: role checks outside dev")
class ApprovalRoutingRoleSecurityTest {

    private record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Route r(HttpMethod method, String path) {
        return new Route(method, path);
    }

    private static final List<Route> POLICY_WRITES = List.of(
            r(HttpMethod.POST, "/api/v1/commercial-policies"),
            r(HttpMethod.POST, "/api/v1/commercial-policies/1/deprecate"));

    private static final List<Route> POLICY_READS = List.of(
            r(HttpMethod.GET, "/api/v1/commercial-policies"),
            r(HttpMethod.GET, "/api/v1/commercial-policies/1"),
            r(HttpMethod.GET, "/api/v1/commercial-policies/applicable"));

    /** Quote-service evaluates on the seller's relayed token, so CPQ.User and the service fallback must pass. */
    private static final List<Route> EVALUATE = List.of(r(HttpMethod.POST, "/api/v1/commercial-policies/evaluate"));

    private static final List<Route> SUBMIT_AND_READS = List.of(
            r(HttpMethod.POST, "/api/v1/approvals"),
            r(HttpMethod.GET, "/api/v1/approvals/1"),
            r(HttpMethod.GET, "/api/v1/approvals/quote/Q-1"),
            r(HttpMethod.GET, "/api/v1/approvals/quote/1"),
            r(HttpMethod.GET, "/api/v1/approvals/pending"),
            r(HttpMethod.GET, "/api/v1/approvals/pending/tier/CFO"),
            r(HttpMethod.GET, "/api/v1/approvals/pending/tier/1"));

    private static final List<Route> MATRIX_ADMIN = List.of(
            r(HttpMethod.POST, "/api/v1/approvals/matrices"),
            r(HttpMethod.GET, "/api/v1/approvals/matrices/1"));

    private static final List<Route> MATRIX_SUBMIT = List.of(r(HttpMethod.POST, "/api/v1/approvals/matrix-submissions"));

    /** History, comments, decisions, inbox and policy exceptions: the deal-desk deciders only. */
    private static final List<Route> DECIDERS = List.of(
            r(HttpMethod.GET, "/api/v1/approvals/quote/Q-1/history"),
            r(HttpMethod.GET, "/api/v1/approvals/quote/1/history"),
            r(HttpMethod.GET, "/api/v1/approvals/1/history"),
            r(HttpMethod.POST, "/api/v1/approvals/1/comments"),
            r(HttpMethod.POST, "/api/v1/approvals/1/approve"),
            r(HttpMethod.POST, "/api/v1/approvals/1/reject"),
            r(HttpMethod.POST, "/api/v1/approvals/1/escalate"),
            r(HttpMethod.GET, "/api/v1/approvals/inbox"),
            r(HttpMethod.POST, "/api/v1/policy-exceptions"));

    private static final String[] TIERS = {"DealDesk", "SalesVP", "CFO"};

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.approval", useDefaultFilters = false,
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

    private static List<Route> all() {
        return Stream.of(POLICY_WRITES, POLICY_READS, EVALUATE, SUBMIT_AND_READS, MATRIX_ADMIN, MATRIX_SUBMIT, DECIDERS)
                .flatMap(List::stream).toList();
    }

    private static String user(String... roles) {
        return TestTokens.user("bob", roles).bearer();
    }

    private static String service() {
        return TestTokens.service("quote-service", "Internal.Invoke").bearer();
    }

    @Test
    @DisplayName("anonymous is 401 on every route")
    void anonymous() throws Exception {
        expect(all(), null, 401, "anonymous");
    }

    @Test
    @DisplayName("a token with no app role is 403 on every route")
    void noRole() throws Exception {
        expect(all(), user(), 403, "no role");
    }

    @Test
    @DisplayName("another tenant's token with no role is refused; tid never grants a role")
    void foreignTenantNoRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        expect(all(), other, 403, "other tenant");
    }

    @Test
    @DisplayName("policy define and deprecate: only Admin passes")
    void policyWrites() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(POLICY_WRITES, user(role), 403, role);
        }
        expect(POLICY_WRITES, service(), 403, "service");
        expect(POLICY_WRITES, user("Admin"), 200, "Admin");
    }

    @Test
    @DisplayName("policy reads: tiers and Admin pass; CPQ.User and a service token do not")
    void policyReads() throws Exception {
        expect(POLICY_READS, user("CPQ.User"), 403, "CPQ.User");
        expect(POLICY_READS, service(), 403, "service");
        for (String role : new String[]{"DealDesk", "SalesVP", "CFO", "Admin"}) {
            expect(POLICY_READS, user(role), 200, role);
        }
    }

    @Test
    @DisplayName("evaluate: the seller's CPQ.User, the tiers and the quote-service fallback pass; Admin does not")
    void evaluate() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(EVALUATE, user(role), 200, role);
        }
        expect(EVALUATE, service(), 200, "service");
        expect(EVALUATE, user("Admin"), 403, "Admin");
        // define stays Admin-only on the same prefix: CPQ.User may POST evaluate but not POST the collection
        assertEquals(403, call(r(HttpMethod.POST, "/api/v1/commercial-policies"), user("CPQ.User")));
    }

    @Test
    @DisplayName("submit and approval reads: CPQ.User, the tiers and the service fallback pass; Admin does not")
    void submitAndReads() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(SUBMIT_AND_READS, user(role), 200, role);
        }
        expect(SUBMIT_AND_READS, service(), 200, "service");
        expect(SUBMIT_AND_READS, user("Admin"), 403, "Admin");
    }

    @Test
    @DisplayName("matrix define and read: tiers and Admin pass; CPQ.User and a service do not")
    void matrixAdmin() throws Exception {
        expect(MATRIX_ADMIN, user("CPQ.User"), 403, "CPQ.User");
        expect(MATRIX_ADMIN, service(), 403, "service");
        for (String role : new String[]{"DealDesk", "SalesVP", "CFO", "Admin"}) {
            expect(MATRIX_ADMIN, user(role), 200, role);
        }
    }

    @Test
    @DisplayName("matrix submit: CPQ.User and the tiers pass; Admin and a service do not")
    void matrixSubmit() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(MATRIX_SUBMIT, user(role), 200, role);
        }
        expect(MATRIX_SUBMIT, user("Admin"), 403, "Admin");
        expect(MATRIX_SUBMIT, service(), 403, "service");
    }

    @Test
    @DisplayName("history, comments, decisions, inbox, exceptions: only the three tiers pass")
    void deciders() throws Exception {
        for (String role : new String[]{"CPQ.User", "Admin"}) {
            expect(DECIDERS, user(role), 403, role);
        }
        expect(DECIDERS, service(), 403, "service");
        for (String role : TIERS) {
            expect(DECIDERS, user(role), 200, role);
        }
    }

    @Test
    @DisplayName("method variants: HEAD, PATCH and DELETE cannot slip past a gate")
    void methodVariants() throws Exception {
        for (String path : List.of("/api/v1/commercial-policies", "/api/v1/commercial-policies/1",
                "/api/v1/commercial-policies/evaluate", "/api/v1/approvals", "/api/v1/approvals/1",
                "/api/v1/approvals/pending", "/api/v1/approvals/quote/Q-1/history", "/api/v1/approvals/inbox",
                "/api/v1/approvals/matrices/1", "/api/v1/policy-exceptions")) {
            for (HttpMethod method : List.of(HttpMethod.HEAD, HttpMethod.PATCH, HttpMethod.DELETE)) {
                assertEquals(403, call(r(method, path), user()), "no role on " + method + " " + path);
                assertEquals(403, call(r(method, path), user("CPQ.User")), "CPQ.User on " + method + " " + path);
            }
        }
        // a method nobody mapped is refused even for the strongest role: no rule yet means no access
        assertEquals(403, call(r(HttpMethod.DELETE, "/api/v1/approvals/1"), user("CFO")));
        assertEquals(403, call(r(HttpMethod.PUT, "/api/v1/commercial-policies/1"), user("DealDesk")));
    }

    @Test
    @DisplayName("trailing-slash variants of a gated path do not get the open treatment")
    void pathVariants() throws Exception {
        for (String path : List.of("/api/v1/commercial-policies/", "/api/v1/commercial-policies/evaluate/",
                "/api/v1/approvals/", "/api/v1/approvals/1/", "/api/v1/approvals/1/history/",
                "/api/v1/approvals/quote/Q-1/history/", "/api/v1/approvals/matrices/",
                "/api/v1/approvals/inbox/", "/api/v1/policy-exceptions/")) {
            assertEquals(403, call(r(HttpMethod.POST, path), user()), "no role on POST " + path);
            assertEquals(403, call(r(HttpMethod.GET, path), user()), "no role on GET " + path);
        }
    }

    /** Every {@code /api/v1/**} route of the real controllers, discovered from their mapping annotations. */
    private static List<Route> discoveredRoutes() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Route> routes = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.opencrm.approval")) {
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
                        : Arrays.stream(mapping.method()).map(m -> HttpMethod.valueOf(m.name())).toList();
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
    @DisplayName("drift guard: every /api/v1 approval-routing route has a role rule; none is open to a role-less token")
    void everyRouteHasARule() throws Exception {
        List<Route> routes = discoveredRoutes();
        assertTrue(routes.size() >= 20, "route discovery found " + routes.size());
        List<String> unguarded = new ArrayList<>();
        List<String> unlisted = new ArrayList<>();
        List<String> listed = all().stream().map(Route::toString).toList();
        for (Route route : routes) {
            if (call(route, user()) == 200) {
                unguarded.add(route.toString());
            }
            if (!listed.contains(route.toString())) {
                unlisted.add(route.toString());
            }
        }
        assertEquals(List.of(), unguarded, "routes with no role rule");
        assertEquals(List.of(), unlisted, "routes the role test does not cover");
    }
}
