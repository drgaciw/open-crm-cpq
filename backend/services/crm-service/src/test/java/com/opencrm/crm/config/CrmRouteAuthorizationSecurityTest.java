package com.opencrm.crm.config;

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
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-961 slice A: crm-service routes were open to any authenticated token. Runs the real chain in {@code jwt} mode
 * with signed tokens (no {@code addFilters=false}); a catch-all probe answers 200, so every status comes from the
 * chain alone. Access is by role only. A {@code tid} claim never stands in for a role.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CrmRouteAuthorizationSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-961 crm routes: role checks outside dev")
class CrmRouteAuthorizationSecurityTest {

    private record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Route r(HttpMethod method, String path) {
        return new Route(method, path);
    }

    /** Commercial-role routes, one or more per controller family, including the held ones. */
    private static final List<Route> COMMERCIAL_ROUTES = List.of(
            r(HttpMethod.GET, "/api/v1/leads/1"),
            r(HttpMethod.POST, "/api/v1/leads"),
            r(HttpMethod.PUT, "/api/v1/leads/1"),
            r(HttpMethod.DELETE, "/api/v1/leads/1"),
            r(HttpMethod.GET, "/api/v1/leads/search"),
            r(HttpMethod.GET, "/api/v1/leads/stats"),
            r(HttpMethod.POST, "/api/v1/leads/1/convert"),
            r(HttpMethod.GET, "/api/v1/deals/1"),
            r(HttpMethod.POST, "/api/v1/deals"),
            r(HttpMethod.POST, "/api/v1/deals/1/win"),
            r(HttpMethod.GET, "/api/v1/deals/analytics/win-loss"),
            r(HttpMethod.GET, "/api/v1/deals/analytics/forecast"),
            r(HttpMethod.GET, "/api/v1/deals/analytics/readiness"),
            r(HttpMethod.GET, "/api/v1/deals/pipeline"),
            r(HttpMethod.GET, "/api/v1/deals/1/recommended-products"),
            r(HttpMethod.DELETE, "/api/v1/deals/1/buying-roles/2"),
            r(HttpMethod.GET, "/api/v1/contacts/1"),
            r(HttpMethod.POST, "/api/v1/contacts"),
            r(HttpMethod.DELETE, "/api/v1/contacts/1"),
            r(HttpMethod.GET, "/api/v1/contacts/search"),
            r(HttpMethod.POST, "/api/v1/contacts/1/facts"),
            r(HttpMethod.POST, "/api/v1/contacts/1/facts/2/accept"),
            r(HttpMethod.GET, "/api/v1/contacts/1/duplicate-candidates"),
            r(HttpMethod.GET, "/api/v1/organizations/1"),
            r(HttpMethod.POST, "/api/v1/organizations"),
            r(HttpMethod.PUT, "/api/v1/organizations/1/parent"),
            r(HttpMethod.GET, "/api/v1/organizations/1/hierarchy"),
            r(HttpMethod.GET, "/api/v1/organizations/1/segment"),
            r(HttpMethod.POST, "/api/v1/organizations/1/facts/2/dismiss"),
            r(HttpMethod.GET, "/api/v1/organizations/1/duplicate-candidates"),
            r(HttpMethod.POST, "/api/v1/organizations/merge"),
            r(HttpMethod.GET, "/api/v1/organizations/partners"),
            r(HttpMethod.GET, "/api/v1/organizations/partners/1"),
            r(HttpMethod.GET, "/api/v1/organizations/partners/1/scopes"),
            r(HttpMethod.GET, "/api/v1/organizations/partners/1/access-check"),
            r(HttpMethod.GET, "/api/v1/activities/1"),
            r(HttpMethod.POST, "/api/v1/activities/1/complete"),
            r(HttpMethod.GET, "/api/v1/mailbox/connections"),
            r(HttpMethod.POST, "/api/v1/mailbox/connections"),
            r(HttpMethod.PUT, "/api/v1/mailbox/connections/1/auto-capture"),
            r(HttpMethod.DELETE, "/api/v1/mailbox/connections/1"),
            r(HttpMethod.POST, "/api/v1/mailbox/connections/1/sync"),
            r(HttpMethod.POST, "/api/v1/mailbox/activities/1/share"),
            r(HttpMethod.GET, "/api/v1/mailbox/connections/1/suggestions"),
            r(HttpMethod.POST, "/api/v1/mailbox/suggestions/1/approve"),
            r(HttpMethod.POST, "/api/v1/mailbox/suggestions/1/dismiss"),
            r(HttpMethod.GET, "/api/v1/guided-sessions/questions"),
            r(HttpMethod.POST, "/api/v1/guided-sessions/1/answers"),
            r(HttpMethod.POST, "/api/v1/guided-sessions/1/derive"),
            r(HttpMethod.GET, "/api/v1/saved-views/1"),
            r(HttpMethod.PUT, "/api/v1/saved-views/1"),
            r(HttpMethod.GET, "/api/v1/playbooks/1"),
            r(HttpMethod.GET, "/api/v1/playbooks/1/steps/next"),
            r(HttpMethod.GET, "/api/v1/field-definitions/1"),
            r(HttpMethod.GET, "/api/v1/field-definitions/1/values"),
            r(HttpMethod.PUT, "/api/v1/field-definitions/1/values"),
            r(HttpMethod.DELETE, "/api/v1/field-definitions/1/values"));

    /** Admin-only routes. */
    private static final List<Route> ADMIN_ROUTES = List.of(
            r(HttpMethod.GET, "/api/v1/audit-entries"),
            r(HttpMethod.POST, "/api/v1/playbooks"),
            r(HttpMethod.PUT, "/api/v1/playbooks/1"),
            r(HttpMethod.POST, "/api/v1/playbooks/1/steps"),
            r(HttpMethod.PUT, "/api/v1/playbooks/1/steps/2"),
            r(HttpMethod.POST, "/api/v1/organizations/territory-rules"),
            r(HttpMethod.GET, "/api/v1/organizations/territory-rules"),
            r(HttpMethod.POST, "/api/v1/organizations/1/territory-assignment"),
            r(HttpMethod.POST, "/api/v1/organizations/partners"),
            r(HttpMethod.POST, "/api/v1/organizations/partners/1/scopes"),
            r(HttpMethod.PUT, "/api/v1/organizations/partners/1/status"),
            r(HttpMethod.PUT, "/api/v1/field-definitions/1"),
            r(HttpMethod.POST, "/api/v1/field-definitions"),
            r(HttpMethod.POST, "/api/v1/field-definitions/1/archive"),
            r(HttpMethod.POST, "/api/v1/field-definitions/1/options"),
            r(HttpMethod.PUT, "/api/v1/field-definitions/1/options/2"),
            r(HttpMethod.POST, "/api/v1/field-definitions/1/options/2/archive"),
            // existing Admin rule (DRG-313) & DRG-516 archive/purge/suppression: must stay Admin-only and unshadowed
            r(HttpMethod.GET, "/api/v1/retention/policies"),
            r(HttpMethod.POST, "/api/v1/retention/legal-holds"),
            r(HttpMethod.POST, "/api/v1/retention/records/CONTACT/1/archive"),
            r(HttpMethod.POST, "/api/v1/retention/records/CONTACT/1/restore"),
            r(HttpMethod.POST, "/api/v1/retention/records/CONTACT/1/purge"),
            r(HttpMethod.GET, "/api/v1/retention/suppressions/contacts"),
            r(HttpMethod.POST, "/api/v1/retention/suppressions/contacts"),
            r(HttpMethod.GET, "/api/v1/retention/suppressions/domains"),
            r(HttpMethod.POST, "/api/v1/retention/suppressions/domains"));

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] NON_ADMIN = {"CPQ.User", "DealDesk", "SalesVP", "CFO"};
    private static final String[] OTHER_APP_ROLES = {"Internal.Invoke", "InstalledBase.Read"};

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.crm", useDefaultFilters = false,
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
        return Stream.of(COMMERCIAL_ROUTES, ADMIN_ROUTES).flatMap(List::stream).toList();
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
    @DisplayName("service tokens and other app roles are 403 on every route")
    void otherIdentities() throws Exception {
        expect(all(), TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
        expect(all(), TestTokens.service("worker").bearer(), 403, "app-only, no role");
        for (String role : OTHER_APP_ROLES) {
            expect(all(), TestTokens.user("bob", role).bearer(), 403, role);
        }
    }

    @Test
    @DisplayName("commercial routes: every commercial role passes")
    void commercialAllowed() throws Exception {
        for (String role : COMMERCIAL) {
            expect(COMMERCIAL_ROUTES, TestTokens.user("bob", role).bearer(), 200, role);
        }
    }

    @Test
    @DisplayName("admin routes: only Admin passes")
    void adminOnly() throws Exception {
        for (String role : NON_ADMIN) {
            expect(ADMIN_ROUTES, TestTokens.user("bob", role).bearer(), 403, role);
        }
        expect(ADMIN_ROUTES, TestTokens.user("alice", "Admin").bearer(), 200, "Admin");
    }

    @Test
    @DisplayName("another tenant's token: tid never grants a role, role-less is 403, a role passes the gate only")
    void foreignTenant() throws Exception {
        String foreign = "11111111-1111-4111-8111-111111111111";
        expect(all(), TestTokens.user("mallory").tenant(foreign).bearer(), 403, "other tenant, no role");
        expect(ADMIN_ROUTES, TestTokens.user("mallory", "CPQ.User").tenant(foreign).bearer(), 403,
                "other tenant, CPQ.User on admin routes");
    }

    @Test
    @DisplayName("method variants and trailing slashes cannot slip past a gate")
    void variants() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String path : List.of("/api/v1/leads", "/api/v1/deals/1", "/api/v1/contacts/", "/api/v1/organizations/1/",
                "/api/v1/audit-entries/", "/api/v1/playbooks/", "/api/v1/organizations/territory-rules/",
                "/api/v1/field-definitions/", "/api/v1/guided-sessions/1", "/api/v1/activities/")) {
            for (HttpMethod method : List.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.PATCH, HttpMethod.DELETE)) {
                assertEquals(403, call(r(method, path), noRole), "no role on " + method + " " + path);
            }
        }
        // PATCH and HEAD on a gated path never get a looser rule than the exact verb: CPQ.User is refused on Admin paths.
        String seller = TestTokens.user("bob", "CPQ.User").bearer();
        assertEquals(403, call(r(HttpMethod.PATCH, "/api/v1/playbooks/1"), seller));
        assertEquals(403, call(r(HttpMethod.PATCH, "/api/v1/field-definitions/1"), seller));
    }

    private enum Access { COMMERCIAL, ADMIN, SALES_OPS_HELD, APPROVER }

    /** Scans the real controllers lazily (no instances), so only the mapping metadata is registered. */
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.crm", useDefaultFilters = false, lazyInit = true,
            includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = RestController.class))
    static class DiscoveryApp {
    }

    /** What the role table says each route is. Independent of the chain's matchers on purpose. */
    private static Access expected(Route route) {
        String p = route.path();
        boolean get = route.method() == HttpMethod.GET;
        if (p.startsWith("/api/v1/audit-entries") || p.startsWith("/api/v1/retention")
                || p.startsWith("/api/v1/organizations/territory-rules")
                || p.matches("/api/v1/organizations/[^/]+/territory-assignment")) {
            return Access.ADMIN;
        }
        if (p.equals("/api/v1/organizations/merge")
                || p.matches("/api/v1/(organizations|contacts)/[^/]+/duplicate-candidates")) {
            return Access.SALES_OPS_HELD;
        }
        if (p.startsWith("/api/v1/organizations/partners")) {
            return get ? Access.COMMERCIAL : Access.ADMIN;
        }
        if (p.startsWith("/api/v1/playbooks")) {
            return get ? Access.COMMERCIAL : Access.ADMIN;
        }
        if (p.startsWith("/api/v1/field-definitions")) {
            boolean values = p.matches("/api/v1/field-definitions/[^/]+/values");
            return get || (values && (route.method() == HttpMethod.PUT || route.method() == HttpMethod.DELETE))
                    ? Access.COMMERCIAL : Access.ADMIN;
        }
        if (p.startsWith("/api/v1/deal-registrations")) {
            return (route.method() == HttpMethod.POST
                    && (p.matches("/api/v1/deal-registrations/[^/]+/(approve|reject)")))
                    ? Access.APPROVER : Access.COMMERCIAL;
        }
        if (p.matches("/api/v1/(leads|deals|contacts|organizations|activities|mailbox|guided-sessions|saved-views)(/.*)?")) {
            return Access.COMMERCIAL;
        }
        throw new AssertionError("route has no entry in the role table: " + route);
    }

    private record Discovery(List<Route> routes, int controllers) {
    }

    /** Every route Spring MVC registers for the real controllers (inherited handlers included). */
    private static Discovery discover() {
        try (var ctx = new AnnotationConfigWebApplicationContext()) {
            ctx.setServletContext(new MockServletContext());
            ctx.register(DiscoveryApp.class);
            ctx.refresh();
            var handlerMapping = ctx.getBean(RequestMappingHandlerMapping.class);
            List<Route> routes = new ArrayList<>();
            Set<Class<?>> controllers = new HashSet<>();
            for (var entry : handlerMapping.getHandlerMethods().entrySet()) {
                RequestMappingInfo info = entry.getKey();
                controllers.add(entry.getValue().getBeanType());
                Set<String> patterns = info.getPathPatternsCondition() == null
                        ? Set.of() : info.getPathPatternsCondition().getPatternValues();
                List<HttpMethod> verbs = info.getMethodsCondition().getMethods().isEmpty()
                        ? List.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)
                        : info.getMethodsCondition().getMethods().stream().map(m -> HttpMethod.valueOf(m.name())).toList();
                for (String pattern : patterns) {
                    for (HttpMethod verb : verbs) {
                        routes.add(r(verb, pattern.replaceAll("\\{[^}]+}", "1")));
                    }
                }
            }
            return new Discovery(routes, controllers.size());
        }
    }

    private static int scannedControllerCount() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        return scanner.findCandidateComponents("com.opencrm.crm").size();
    }

    @Test
    @DisplayName("drift guard: every route Spring MVC registers has the role class the table says, nothing is unguarded")
    void everyRouteHasItsRoleClass() throws Exception {
        Discovery discovery = discover();
        assertEquals(scannedControllerCount(), discovery.controllers(),
                "every @RestController must contribute at least one registered route");
        assertTrue(!discovery.routes().isEmpty(), "no routes registered");
        String roleless = TestTokens.user("bob").bearer();
        String seller = TestTokens.user("bob", "CPQ.User").bearer();
        String admin = TestTokens.user("alice", "Admin").bearer();
        String salesOps = TestTokens.user("carol", "SalesOps.AccountMerge").bearer();
        List<String> wrong = new ArrayList<>();
        for (Route route : discovery.routes()) {
            Access access = expected(route);
            check(wrong, route, "anonymous", call(route, null), 401);
            check(wrong, route, "no role", call(route, roleless), 403);
            check(wrong, route, "CPQ.User", call(route, seller),
                    access == Access.ADMIN || access == Access.APPROVER ? 403 : 200);
            check(wrong, route, "Admin", call(route, admin), 200);
            check(wrong, route, "SalesOps.AccountMerge", call(route, salesOps),
                    access == Access.SALES_OPS_HELD ? 200 : 403);
        }
        assertEquals(List.of(), wrong, "routes whose role class differs from the table (" + discovery.routes().size()
                + " routes, " + discovery.controllers() + " controllers)");
    }

    private static void check(List<String> wrong, Route route, String who, int actual, int expected) {
        if (actual != expected) {
            wrong.add(route + " as " + who + ": expected " + expected + " got " + actual);
        }
    }
}

