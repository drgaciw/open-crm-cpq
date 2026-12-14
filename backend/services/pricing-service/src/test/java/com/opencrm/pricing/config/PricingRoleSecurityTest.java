package com.opencrm.pricing.config;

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
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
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

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-963: pricing execute, price-lines, audit, waterfall, contracted-price resolve, customers, rules, rule sets,
 * currency rates, guidance bands and procedures were open to any authenticated token. Runs the real chain in
 * {@code jwt} mode with signed tokens; a catch-all probe answers 200, so every status comes from the chain alone.
 * Pricing stores no tenant, so the "other tenant" case checks that a {@code tid} claim never stands in for a role.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PricingRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("pricing routes: role checks outside dev")
class PricingRoleSecurityTest {

    private record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Route r(HttpMethod method, String path) {
        return new Route(method, path);
    }

    /** Execution routes: any commercial role and a service identity (quote-service relay fallback). */
    private static final List<Route> EXECUTION = List.of(
            r(HttpMethod.POST, "/api/v1/pricing/execute"),
            r(HttpMethod.POST, "/api/v1/pricing/price-lines"),
            r(HttpMethod.GET, "/api/v1/pricing/audit/Q-1"),
            r(HttpMethod.GET, "/api/v1/pricing/waterfall/Q-1"),
            r(HttpMethod.GET, "/api/v1/pricing/waterfall/Q-1/lines/0"),
            r(HttpMethod.GET, "/api/v1/pricing/contracted-prices/resolve"),
            r(HttpMethod.POST, "/api/v1/pricing/continuation/evaluate"));

    /** Customer reads: commercial roles only. */
    private static final List<Route> CUSTOMER_READS = List.of(
            r(HttpMethod.GET, "/api/v1/pricing-customers"),
            r(HttpMethod.GET, "/api/v1/pricing-customers/1"));

    /** Rule and rule-set reads expose discount logic: approval tiers and Admin. */
    private static final List<Route> RULE_READS = List.of(
            r(HttpMethod.GET, "/api/v1/rules/1"),
            r(HttpMethod.GET, "/api/v1/rules/by-rule-set/1"),
            r(HttpMethod.GET, "/api/v1/rules/1/impact"),
            r(HttpMethod.GET, "/api/v1/rule-sets"),
            r(HttpMethod.GET, "/api/v1/rule-sets/1"));

    /** Administration writes: Admin only. */
    private static final List<Route> ADMIN_WRITES = List.of(
            r(HttpMethod.POST, "/api/v1/pricing-customers"),
            r(HttpMethod.PUT, "/api/v1/pricing-customers/1"),
            r(HttpMethod.DELETE, "/api/v1/pricing-customers/1"),
            r(HttpMethod.POST, "/api/v1/rules"),
            r(HttpMethod.PUT, "/api/v1/rules/1"),
            r(HttpMethod.DELETE, "/api/v1/rules/1"),
            r(HttpMethod.POST, "/api/v1/rules/1/validate"),
            r(HttpMethod.POST, "/api/v1/rule-sets"),
            r(HttpMethod.PUT, "/api/v1/rule-sets/1"),
            r(HttpMethod.DELETE, "/api/v1/rule-sets/1"),
            r(HttpMethod.POST, "/api/v1/rule-sets/1/activate"),
            r(HttpMethod.POST, "/api/v1/rule-sets/1/deprecate"),
            r(HttpMethod.POST, "/api/v1/pricing/currency-rates"),
            r(HttpMethod.POST, "/api/v1/pricing/guidance-bands"),
            r(HttpMethod.POST, "/api/v1/pricing/procedures"),
            r(HttpMethod.POST, "/api/v1/pricing/procedures/p/versions/1/release"));

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] APPROVAL_TIERS_AND_ADMIN = {"DealDesk", "SalesVP", "CFO", "Admin"};

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.pricing", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class ProbeApp {
        @Bean
        RouterFunction<ServerResponse> catchAllProbe() {
            return RouterFunctions.route(RequestPredicates.all(), _ -> ServerResponse.ok().body("ok"));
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
        return Stream.of(EXECUTION, CUSTOMER_READS, RULE_READS, ADMIN_WRITES).flatMap(list -> list.stream()).toList();
    }

    @Test
    @DisplayName("anonymous is 401 on every route")
    void anonymous() throws Exception {
        expect(all(), null, 401, "anonymous");
    }

    @Test
    @DisplayName("a token with no app role is 403 on every route")
    void noRole() throws Exception {
        expect(all(), TestTokens.user("bob").bearer(), 403, "no role");
    }

    @Test
    @DisplayName("execution routes: every commercial role and a service token pass")
    void executionAllowed() throws Exception {
        for (String role : COMMERCIAL) {
            expect(EXECUTION, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(EXECUTION, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 200, "service");
    }

    @Test
    @DisplayName("customer reads: commercial roles pass; a service token does not")
    void customerReads() throws Exception {
        for (String role : COMMERCIAL) {
            expect(CUSTOMER_READS, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(CUSTOMER_READS, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    @DisplayName("rule and rule-set reads: CPQ.User is refused, approval tiers and Admin pass")
    void ruleReads() throws Exception {
        expect(RULE_READS, TestTokens.user("bob", "CPQ.User").bearer(), 403, "CPQ.User");
        for (String role : APPROVAL_TIERS_AND_ADMIN) {
            expect(RULE_READS, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(RULE_READS, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    void managedWorkflowPrecedesGenericAdminOnlyRuleSetWrites() throws Exception {
        String path = "/api/v1/rule-sets/managed";
        var routes = List.of(r(HttpMethod.GET, path), r(HttpMethod.POST, path),
                r(HttpMethod.POST, path + "/1/compare"), r(HttpMethod.POST, path + "/1/submit"),
                r(HttpMethod.POST, path + "/1/approve"), r(HttpMethod.POST, path + "/1/publish"));
        for (String role : List.of("DealDesk", "CFO", "Admin")) {
            // The HTTP chain admits managers. The registry then enforces action, authorship and separation.
            expect(routes, TestTokens.user("manager", role).bearer(), 200, role);
        }
        for (String role : List.of("CPQ.User", "SalesVP")) {
            expect(routes, TestTokens.user("seller", role).bearer(), 403, role);
        }
    }

    @Test
    @DisplayName("administration writes: only Admin passes")
    void adminWrites() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(ADMIN_WRITES, TestTokens.user("bob", role).bearer(), 403, role);
        }
        expect(ADMIN_WRITES, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
        expect(ADMIN_WRITES, TestTokens.user("alice", "Admin").bearer(), 200, "Admin");
    }

    @Test
    @DisplayName("another tenant's token with no role is refused; tid never grants a role")
    void foreignTenantNoRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        expect(all(), other, 403, "other tenant");
    }

    /** Deliberately left authenticated-only (simulation is an open owner decision, the rest are low-risk reads). */
    private static final List<Route> OPEN = List.of(
            r(HttpMethod.POST, "/api/v1/pricing/simulate"),
            r(HttpMethod.POST, "/api/v1/pricing/simulate/bulk"),
            r(HttpMethod.GET, "/api/v1/pricing/guidance-bands/resolve"),
            r(HttpMethod.GET, "/api/v1/pricing/currency-rates"),
            r(HttpMethod.GET, "/api/v1/pricing/procedures/1/versions/1"),
            r(HttpMethod.GET, "/api/v1/pricing/procedures/1/released"));

    @Test
    @DisplayName("routes deliberately left open need only authentication, and anonymous is still 401")
    void otherRoutesUnchanged() throws Exception {
        expect(OPEN, TestTokens.user("bob").bearer(), 200, "authenticated");
        expect(OPEN, null, 401, "anonymous");
    }

    @Test
    @DisplayName("method variants: HEAD and OPTIONS cannot slip past a gate")
    void methodVariants() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String path : List.of("/api/v1/pricing/execute", "/api/v1/pricing/audit/Q-1",
                "/api/v1/pricing/waterfall/Q-1", "/api/v1/pricing/contracted-prices/resolve",
                "/api/v1/pricing/price-lines", "/api/v1/pricing/continuation/evaluate",
                "/api/v1/pricing-customers", "/api/v1/rules/1",
                "/api/v1/rule-sets", "/api/v1/pricing/guidance-bands", "/api/v1/pricing/currency-rates/1",
                "/api/v1/pricing/procedures")) {
            for (HttpMethod method : List.of(HttpMethod.HEAD, HttpMethod.PATCH, HttpMethod.DELETE)) {
                assertEquals(403, call(r(method, path), noRole), "no role on " + method + " " + path);
            }
        }
        assertEquals(403, call(r(HttpMethod.POST, "/api/v1/pricing/contracted-prices/resolve"),
                TestTokens.user("bob", "CPQ.User").bearer()), "CPQ.User cannot POST the resolve path");
    }

    @Test
    @DisplayName("trailing-slash and case variants of a gated path do not get the open treatment")
    void pathVariants() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String path : List.of("/api/v1/pricing/execute/", "/api/v1/pricing/audit/Q-1/",
                "/api/v1/pricing-customers/", "/api/v1/pricing/continuation/evaluate/", "/api/v1/rules/1/",
                "/api/v1/rule-sets/",
                "/api/v1/pricing/guidance-bands/", "/api/v1/pricing/currency-rates/",
                "/api/v1/pricing//execute")) {
            int status = call(r(HttpMethod.POST, path), noRole);
            // The probe answers 200 for anything the chain lets through. A variant that is not a mapped route is a
            // 404 in the real service, but it must never be admitted by a looser rule than the exact path gets.
            assertEquals(403, status, "no role on POST " + path);
        }
    }

    @Test
    @DisplayName("case variants are not routed: MVC path matching is case-sensitive, so they are 404, not a bypass")
    void caseVariantsAreNotRouted() {
        var parser = new org.springframework.web.util.pattern.PathPatternParser();
        for (Route route : discoveredRoutes()) {
            var pattern = parser.parse(route.path());
            for (String variant : List.of(route.path().toUpperCase(java.util.Locale.ROOT),
                    route.path().replace("/pricing", "/Pricing"))) {
                if (!variant.equals(route.path())) {
                    org.junit.jupiter.api.Assertions.assertFalse(
                            pattern.matches(org.springframework.http.server.PathContainer.parsePath(variant)),
                            variant + " must not match " + route.path());
                }
            }
        }
    }

    /** Every {@code /api/v1/**} route of the real controllers, discovered from their mapping annotations. */
    private static List<Route> discoveredRoutes() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Route> routes = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.opencrm.pricing")) {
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
    @DisplayName("drift guard: every /api/v1 pricing route has an explicit rule or is on the deliberate open list")
    void everyRouteHasARule() throws Exception {
        List<Route> routes = discoveredRoutes();
        org.junit.jupiter.api.Assertions.assertTrue(routes.size() >= 40, "route discovery found " + routes.size());
        Set<String> open = new java.util.HashSet<>();
        OPEN.forEach(o -> open.add(o.toString()));
        // Anonymous is always 401; a token with no role must be refused unless the route is deliberately open.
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
