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

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    /** Invoke, stream, and enrichment re-enrich: commercial roles. */
    private static final List<Route> INVOKE = List.of(
            r(HttpMethod.POST, "/api/v1/ai/agents/deal-strategist/invoke"),
            r(HttpMethod.POST, "/api/v1/ai/agents/deal-strategist/stream"),
            r(HttpMethod.POST, "/api/v1/ai/orchestrations/deal-desk/invoke"),
            r(HttpMethod.POST, "/api/v1/ai/orchestrations/deal-desk/stream"),
            r(HttpMethod.POST, "/api/v1/ai/enrichment/contacts/42/re-enrich"),
            r(HttpMethod.POST, "/api/v1/ai/enrichment/organizations/42/re-enrich"));

    /** Enrichment internal creation-event intake: Internal.Invoke only. */
    private static final List<Route> ENRICHMENT_INTERNAL = List.of(
            r(HttpMethod.POST, "/api/v1/ai/enrichment/internal/events/contact-created"),
            r(HttpMethod.POST, "/api/v1/ai/enrichment/internal/events/organization-created"));

    /** Selling-profile read: commercial roles (the profile feeds the agents' context). */
    private static final List<Route> PROFILE_READ = List.of(r(HttpMethod.GET, "/api/v1/ai/selling-profile"));

    /** Selling-profile writes: Admin only. */
    private static final List<Route> PROFILE_WRITE = List.of(
            r(HttpMethod.PUT, "/api/v1/ai/selling-profile"),
            r(HttpMethod.POST, "/api/v1/ai/selling-profile/ingest-url"));

    /** Decision service reads & evaluate (DRG-1069..1071): commercial roles. */
    private static final List<Route> DECISION_READ_AND_EVAL = List.of(
            r(HttpMethod.GET, "/api/v1/ai/decisions/rubrics/deal-priority"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/evaluate"));

    /** Decision rubric authoring/lifecycle &amp; governance simulation/validation (DRG-1069/1072/1073): Admin and DealDesk. */
    private static final List<Route> DECISION_AUTHOR = List.of(
            r(HttpMethod.POST, "/api/v1/ai/decisions/rubrics"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/rubrics/00000000-0000-4000-8000-000000000001/test"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/rubrics/00000000-0000-4000-8000-000000000001/activate"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/rubrics/deal-priority/rollback"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/simulations"),
            r(HttpMethod.POST, "/api/v1/ai/decisions/outcomes/validate"));

    /** Decision rubric independent approval (DRG-1069): DealDesk, SalesVP, CFO, Admin. */
    private static final List<Route> DECISION_APPROVE = List.of(
            r(HttpMethod.POST, "/api/v1/ai/decisions/rubrics/00000000-0000-4000-8000-000000000001/approve"));

    /** Deliberately left authenticated-only: the agent and workflow listings. */
    private static final List<Route> OPEN = List.of(
            r(HttpMethod.GET, "/api/v1/ai/agents"),
            r(HttpMethod.GET, "/api/v1/ai/orchestrations"));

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

    private static List<Route> gated() {
        return Stream.of(LEDGER, USAGE, INVOKE, ENRICHMENT_INTERNAL, PROFILE_READ, PROFILE_WRITE,
                        DECISION_READ_AND_EVAL, DECISION_AUTHOR, DECISION_APPROVE)
                .flatMap(list -> list.stream()).toList();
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
    @DisplayName("selling-profile: reads need a commercial role, writes need Admin; WorkspaceAdmin is not a role")
    void sellingProfile() throws Exception {
        for (String role : COMMERCIAL) {
            expect(PROFILE_READ, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(PROFILE_READ, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "WorkspaceAdmin"}) {
            expect(PROFILE_WRITE, TestTokens.user("bob", role).bearer(), 403, role);
        }
        expect(PROFILE_WRITE, TestTokens.user("alice", "Admin").bearer(), 200, "Admin");
    }

    @Test
    @DisplayName("Internal.Invoke is deliberately refused on invoke and stream")
    void internalRefusedOnInvoke() throws Exception {
        expect(INVOKE, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    @DisplayName("enrichment internal event intake: Internal.Invoke passes; every commercial role is refused")
    void enrichmentInternalRequiresInternalInvokeOnly() throws Exception {
        expect(ENRICHMENT_INTERNAL, TestTokens.service("crm-service", "Internal.Invoke").bearer(), 200, "Internal.Invoke");
        for (String role : COMMERCIAL) {
            expect(ENRICHMENT_INTERNAL, TestTokens.user("alice", role).bearer(), 403, role);
        }
    }

    @Test
    @DisplayName("DRG-1069..1071 decision service routes enforce commercial read/eval, approver, and author roles")
    void decisionServiceRoles() throws Exception {
        for (String role : COMMERCIAL) {
            expect(DECISION_READ_AND_EVAL, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(DECISION_READ_AND_EVAL, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");

        for (String role : new String[]{"CPQ.User", "SalesVP", "CFO"}) {
            expect(DECISION_AUTHOR, TestTokens.user("bob", role).bearer(), 403, role);
        }
        for (String role : new String[]{"DealDesk", "Admin"}) {
            expect(DECISION_AUTHOR, TestTokens.user("alice", role).bearer(), 200, role);
        }

        expect(DECISION_APPROVE, TestTokens.user("bob", "CPQ.User").bearer(), 403, "CPQ.User");
        for (String role : USAGE_ROLES) {
            expect(DECISION_APPROVE, TestTokens.user("approver", role).bearer(), 200, role);
        }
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
}
