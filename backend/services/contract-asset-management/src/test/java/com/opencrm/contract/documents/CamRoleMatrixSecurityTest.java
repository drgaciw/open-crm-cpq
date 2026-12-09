package com.opencrm.contract.documents;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.controller.RampScheduleController;
import com.opencrm.contract.controller.SubscriptionController;
import com.opencrm.contract.service.RampScheduleService;
import com.opencrm.contract.service.SubscriptionDetailService;
import com.opencrm.contract.service.SubscriptionService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-958 role matrix for the subscription, ramp-schedule and amendment routes, through the real
 * {@code libs/security} chain with signed tokens: anonymous is 401, a role outside the set is 403 and reaches no
 * service, a role inside the set gets past the chain. Roles only, no account scoping.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CamRoleMatrixSecurityTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class CamRoleMatrixSecurityTest {

    private static final String[] ALL_ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin",
            "InstalledBase.Read", "Internal.Invoke", "NotARealRole"};
    private static final Set<String> COMMERCIAL = Set.of("CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin");
    private static final Set<String> TIERS = Set.of("DealDesk", "SalesVP", "CFO", "Admin");
    private static final Set<String> COMMERCIAL_AND_INTERNAL = Set.of("CPQ.User", "DealDesk", "SalesVP", "CFO",
            "Admin", "Internal.Invoke");

    private static final SubscriptionService SUBSCRIPTIONS = mock(SubscriptionService.class);
    private static final SubscriptionDetailService DETAIL = mock(SubscriptionDetailService.class);
    private static final RampScheduleService RAMP = mock(RampScheduleService.class);
    private static final AmendmentDocumentService DOCUMENTS = mock(AmendmentDocumentService.class);
    private static final AmendmentRevisionService REVISIONS = mock(AmendmentRevisionService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.contract.security")
    @Import({TestJwtDecoderConfiguration.class, SubscriptionController.class, RampScheduleController.class,
            AmendmentController.class, GlobalExceptionHandler.class})
    static class App {
        @Bean SubscriptionService subscriptionService() { return SUBSCRIPTIONS; }
        @Bean SubscriptionDetailService subscriptionDetailService() { return DETAIL; }
        @Bean RampScheduleService rampScheduleService() { return RAMP; }
        @Bean AmendmentDocumentService amendmentDocumentService() { return DOCUMENTS; }
        @Bean AmendmentRevisionService amendmentRevisionService() { return REVISIONS; }
    }

    private record Route(String name, HttpMethod method, String path, Set<String> allowed) {
        MockHttpServletRequestBuilder request() {
            MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.request(method, path)
                    .contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", "k-1");
            return method == HttpMethod.POST ? builder.content("{\"version\":1,\"approvalRef\":\"APPR-1\"}") : builder;
        }
    }

    private static final String AMENDMENT = "/api/v1/amendments/" + UUID.randomUUID();
    private static final List<Route> ROUTES = routes();

    private static List<Route> routes() {
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("list", HttpMethod.GET, "/api/v1/subscriptions", COMMERCIAL));
        routes.add(new Route("by id", HttpMethod.GET, "/api/v1/subscriptions/1", COMMERCIAL));
        routes.add(new Route("by customer", HttpMethod.GET, "/api/v1/subscriptions/customer/C-1", COMMERCIAL));
        routes.add(new Route("by status", HttpMethod.GET, "/api/v1/subscriptions/status/ACTIVE", COMMERCIAL));
        routes.add(new Route("ramp by number", HttpMethod.GET, "/api/v1/subscriptions/by-number/SUB-1/ramp-schedule",
                COMMERCIAL_AND_INTERNAL));
        routes.add(new Route("ramp by id", HttpMethod.GET, "/api/v1/subscriptions/1/ramp-schedule",
                COMMERCIAL_AND_INTERNAL));
        routes.add(new Route("activate", HttpMethod.POST, "/api/v1/subscriptions/1/activate", TIERS));
        routes.add(new Route("suspend", HttpMethod.POST, "/api/v1/subscriptions/1/suspend", TIERS));
        routes.add(new Route("cancel", HttpMethod.POST, "/api/v1/subscriptions/1/cancel", TIERS));
        routes.add(new Route("amendment list", HttpMethod.GET, "/api/v1/contracts/" + UUID.randomUUID() + "/amendments",
                COMMERCIAL));
        routes.add(new Route("amendment create", HttpMethod.POST, "/api/v1/contracts/" + UUID.randomUUID() + "/amendments",
                COMMERCIAL));
        routes.add(new Route("amendment read", HttpMethod.GET, AMENDMENT, COMMERCIAL));
        routes.add(new Route("amendment revise", HttpMethod.POST, AMENDMENT + "/revisions", COMMERCIAL));
        routes.add(new Route("amendment submit", HttpMethod.POST, AMENDMENT + ":submit", COMMERCIAL));
        routes.add(new Route("amendment withdraw", HttpMethod.POST, AMENDMENT + ":withdraw", COMMERCIAL));
        routes.add(new Route("amendment send for signature", HttpMethod.POST, AMENDMENT + ":send-for-signature",
                COMMERCIAL));
        routes.add(new Route("amendment record approval", HttpMethod.POST, AMENDMENT + ":record-approval", TIERS));
        routes.add(new Route("amendment accept", HttpMethod.POST, AMENDMENT + ":accept", TIERS));
        routes.add(new Route("amendment execute", HttpMethod.POST, AMENDMENT + ":execute", TIERS));
        return routes;
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(SUBSCRIPTIONS, DETAIL, RAMP, DOCUMENTS, REVISIONS);
        when(DOCUMENTS.listByContractForTenant(any(), anyInt(), anyInt(), any()))
                .thenReturn(new AmendmentPageView(List.of(), 0, 20, 0L, 0));
        when(DOCUMENTS.createForHttp(any(), any(), any())).thenReturn(mock(AmendmentOutcome.class));
        when(REVISIONS.openForHttp(any(), any(), any())).thenReturn(mock(AmendmentOutcome.class));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anonymousIsUnauthorizedOnEveryRoute() throws Exception {
        for (Route route : ROUTES) {
            assertThat(status(route.request())).as(route.name()).isEqualTo(401);
        }
        verifyNoInteractions(SUBSCRIPTIONS, DETAIL, RAMP, DOCUMENTS, REVISIONS);
    }

    @Test
    void everyRoleIsAllowedOrRefusedAsTheMatrixSays() throws Exception {
        for (Route route : ROUTES) {
            for (String role : ALL_ROLES) {
                String bearer = (role.equals("Internal.Invoke") ? TestTokens.service("quote-service", role)
                        : TestTokens.user("caller", role)).bearer();
                int status = status(route.request().header(HttpHeaders.AUTHORIZATION, bearer));
                if (route.allowed().contains(role)) {
                    assertThat(status).as("%s allowed for %s", route.name(), role).isNotIn(401, 403);
                } else {
                    assertThat(status).as("%s refused for %s", route.name(), role).isEqualTo(403);
                }
            }
        }
    }

    @Test
    void aRolelessTokenIsForbiddenOnEveryRoute() throws Exception {
        String bearer = TestTokens.user("caller").bearer();
        for (Route route : ROUTES) {
            assertThat(status(route.request().header(HttpHeaders.AUTHORIZATION, bearer))).as(route.name()).isEqualTo(403);
        }
    }

    /** A refused caller reaches no service, so nothing is read, written or published. */
    @Test
    void aRefusedCallerReachesNoService() throws Exception {
        String bearer = TestTokens.user("caller", "NotARealRole").bearer();
        for (Route route : ROUTES) {
            status(route.request().header(HttpHeaders.AUTHORIZATION, bearer));
        }
        verifyNoInteractions(SUBSCRIPTIONS, DETAIL, RAMP, DOCUMENTS, REVISIONS);
    }

    @Test
    void internalInvokeIsAdmittedOnlyOnTheByNumberRampScheduleGet() throws Exception {
        String service = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        assertThat(status(MockMvcRequestBuilders.get("/api/v1/subscriptions/by-number/SUB-1/ramp-schedule")
                .header(HttpHeaders.AUTHORIZATION, service))).isNotIn(401, 403);
        assertThat(status(MockMvcRequestBuilders.get("/api/v1/subscriptions/by-number/SUB-1")
                .header(HttpHeaders.AUTHORIZATION, service))).isEqualTo(403);
        assertThat(status(MockMvcRequestBuilders.post("/api/v1/subscriptions/by-number/SUB-1/ramp-schedule")
                .header(HttpHeaders.AUTHORIZATION, service))).isEqualTo(403);
    }

    /** The internal ramp read keeps its baseline rule: Internal.Invoke only. */
    @Test
    void theInternalRampReadStaysInternalOnly() throws Exception {
        String path = "/internal/v1/subscriptions/by-number/SUB-1/ramp-schedule";
        assertThat(status(MockMvcRequestBuilders.get(path).header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("caller", "Admin").bearer()))).isEqualTo(403);
        assertThat(status(MockMvcRequestBuilders.get(path).header(HttpHeaders.AUTHORIZATION,
                TestTokens.service("quote-service", "Internal.Invoke").bearer()))).isNotIn(401, 403);
    }

    /** HEAD, PUT, DELETE, PATCH and a trailing slash meet the same role rule as the mapped method. */
    @Test
    void unexpectedMethodsAndTrailingSlashAreRefusedForARefusedRole() throws Exception {
        String bearer = TestTokens.user("caller", "InstalledBase.Read").bearer();
        for (Route route : ROUTES) {
            for (HttpMethod method : new HttpMethod[] {HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST,
                    HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH}) {
                for (String path : new String[] {route.path(), route.path() + "/"}) {
                    assertThat(status(MockMvcRequestBuilders.request(method, path)
                            .header(HttpHeaders.AUTHORIZATION, bearer)))
                            .as("%s %s %s", route.name(), method, path).isEqualTo(403);
                    assertThat(status(MockMvcRequestBuilders.request(method, path)))
                            .as("anonymous %s %s %s", route.name(), method, path).isEqualTo(401);
                }
            }
        }
        verifyNoInteractions(SUBSCRIPTIONS, DETAIL, RAMP, DOCUMENTS, REVISIONS);
    }

    /** HEAD of a gated read is gated like the GET (commercial roles only), so it cannot bypass the role rule. */
    @Test
    void headFollowsTheRoleRuleOfTheGet() throws Exception {
        for (Route route : ROUTES) {
            if (route.method() != HttpMethod.GET) {
                continue;
            }
            for (String role : ALL_ROLES) {
                String bearer = (role.equals("Internal.Invoke") ? TestTokens.service("quote-service", role)
                        : TestTokens.user("caller", role)).bearer();
                int status = status(MockMvcRequestBuilders.head(route.path()).header(HttpHeaders.AUTHORIZATION, bearer));
                // The Internal.Invoke carve-out is GET only; HEAD falls to the commercial roles.
                if (route.allowed().contains(role) && !role.equals("Internal.Invoke")) {
                    assertThat(status).as("HEAD %s allowed for %s", route.name(), role).isNotIn(401, 403);
                } else {
                    assertThat(status).as("HEAD %s refused for %s", route.name(), role).isEqualTo(403);
                }
            }
        }
    }

    /**
     * Route-drift guard: every mapping the controllers declare under the subscription and amendment trees, for every
     * method it declares, is gated beyond "authenticated". A route added later without a role rule fails here.
     */
    @Test
    void everyMappedRouteUnderTheGatedTreesHasARoleRule() throws Exception {
        RequestMappingHandlerMapping mappings = context.getBean(RequestMappingHandlerMapping.class);
        String roleless = TestTokens.user("caller").bearer();
        int checked = 0;
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var info = entry.getKey();
            if (info.getPathPatternsCondition() == null) {
                continue;
            }
            for (var pattern : info.getPathPatternsCondition().getPatterns()) {
                String raw = pattern.getPatternString();
                if (!(raw.startsWith("/api/v1/subscriptions") || raw.startsWith("/api/v1/amendments")
                        || (raw.startsWith("/api/v1/contracts/") && raw.contains("/amendments")))) {
                    continue;
                }
                String path = raw.replaceAll("\\{[^}]+}", "1");
                var methods = info.getMethodsCondition().getMethods();
                for (var method : methods.isEmpty()
                        ? java.util.Set.of(org.springframework.web.bind.annotation.RequestMethod.GET) : methods) {
                    assertThat(status(MockMvcRequestBuilders.request(HttpMethod.valueOf(method.name()), path)
                            .header(HttpHeaders.AUTHORIZATION, roleless)))
                            .as("%s %s has a role rule", method, raw).isEqualTo(403);
                    checked++;
                }
            }
        }
        assertThat(checked).as("mapped routes checked").isGreaterThanOrEqualTo(ROUTES.size());
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }
}
