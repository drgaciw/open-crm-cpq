package com.opencrm.pricing.config;

import com.opencrm.pricing.continuation.ContinuationEvaluateController;
import com.opencrm.pricing.continuation.ContinuationEvaluateResponse;
import com.opencrm.pricing.continuation.ContinuationEvaluationService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-974 AC3. Role matrix of the continuation evaluate route through the real {@code libs/security} chain with the
 * real {@code PricingRoleSecurityConfiguration} and signed tokens. The rule table below is the single source: the
 * route set is asserted against {@code RequestMappingHandlerMapping} of this context, so a new route in the package
 * cannot ship without a row. Access is by role alone: the route reads no tenant-owned row, so a {@code tid} claim
 * neither grants nor blocks (a token from another tenant behaves like any other token of the same roles).
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ContinuationEvaluateRoleSecurityTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("pricing continuation evaluate: role matrix on the real chain")
class ContinuationEvaluateRoleSecurityTest {

    private static final String[] ALL_ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin",
            "InstalledBase.Read", "Internal.Invoke", "Legal", "NotARealRole"};
    /** The execution role group of #1263: five commercial roles plus the service identity. */
    private static final Set<String> EXECUTION = Set.of("CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin", "Internal.Invoke");

    private static final ContinuationEvaluationService SERVICE = Mockito.mock(ContinuationEvaluationService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ContinuationEvaluateController.class,
            PricingRoleSecurityConfiguration.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        ContinuationEvaluationService continuationEvaluationService() {
            return SERVICE;
        }
    }

    /** The one rule table: method, path, allowed roles. */
    private record Rule(HttpMethod method, String path, Set<String> allowed) {
        MockHttpServletRequestBuilder request() {
            return MockMvcRequestBuilders.request(method, path).contentType(MediaType.APPLICATION_JSON).content("""
                    {"currency":"USD","lines":[{"lineRef":"l1","action":"ADD","quantitySemantics":"ABSOLUTE",
                    "startQuantity":"0","deltaQuantity":"1","endQuantity":"1","effectiveFrom":"2026-11-01",
                    "productExternalId":"sku"}]}""");
        }
    }

    private static final List<Rule> RULES = List.of(
            new Rule(HttpMethod.POST, "/api/v1/pricing/continuation/evaluate", EXECUTION));

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        Mockito.reset(SERVICE);
        when(SERVICE.evaluate(any())).thenReturn(new ContinuationEvaluateResponse("t", "p", "1", List.of()));
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private static String bearer(String role) {
        return (role.equals("Internal.Invoke") ? TestTokens.service("quote-service", role)
                : TestTokens.user("caller", role)).bearer();
    }

    @Test
    @DisplayName("anonymous is 401 and reaches no service")
    void anonymous() throws Exception {
        for (Rule rule : RULES) {
            assertThat(status(rule.request())).isEqualTo(401);
        }
        verifyNoInteractions(SERVICE);
    }

    @Test
    @DisplayName("every role is allowed or refused exactly as the table says; a refusal reaches no service")
    void matrix() throws Exception {
        for (Rule rule : RULES) {
            for (String role : ALL_ROLES) {
                int status = status(rule.request().header(HttpHeaders.AUTHORIZATION, bearer(role)));
                if (rule.allowed().contains(role)) {
                    assertThat(status).as("%s allowed for %s", rule.path(), role).isEqualTo(200);
                } else {
                    assertThat(status).as("%s refused for %s", rule.path(), role).isEqualTo(403);
                }
            }
        }
        verify(SERVICE, Mockito.times((int) RULES.stream().mapToLong(r -> r.allowed().size()).sum())).evaluate(any());
    }

    @Test
    @DisplayName("a roleless token is 403 whatever its tenant; a tid claim never stands in for a role")
    void rolelessAndForeignTenant() throws Exception {
        String roleless = TestTokens.user("caller").bearer();
        String foreign = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        for (Rule rule : RULES) {
            assertThat(status(rule.request().header(HttpHeaders.AUTHORIZATION, roleless))).isEqualTo(403);
            assertThat(status(rule.request().header(HttpHeaders.AUTHORIZATION, foreign))).isEqualTo(403);
        }
        verifyNoInteractions(SERVICE);
    }

    @Test
    @DisplayName("DRG-983: no tenant gate exists; a role-holding caller is served whatever its tid (none, own or foreign)")
    void roleHolderIsServedWhateverItsTenant() throws Exception {
        // Owner question on the PR: pricing rule sets are global (no tenant column), so there is no TENANT_REQUIRED or
        // cross-tenant 404 to assert. This pins the real behaviour: the rule table above is the only gate.
        String tidLess = TestTokens.user("caller", "CPQ.User").bearer();
        String foreign = TestTokens.user("mallory", "CPQ.User").tenant("11111111-1111-4111-8111-111111111111").bearer();
        for (Rule rule : RULES) {
            assertThat(status(rule.request().header(HttpHeaders.AUTHORIZATION, tidLess))).isEqualTo(200);
            assertThat(status(rule.request().header(HttpHeaders.AUTHORIZATION, foreign))).isEqualTo(200);
        }
        verify(SERVICE, Mockito.times(2 * RULES.size())).evaluate(any());
    }

    @Test
    @DisplayName("other verbs and a trailing slash are refused for a refused caller and 401 anonymously")
    void verbsAndPathVariants() throws Exception {
        String refused = TestTokens.user("caller", "NotARealRole").bearer();
        for (String path : new String[] {"/api/v1/pricing/continuation/evaluate", "/api/v1/pricing/continuation/evaluate/",
                "/api/v1/pricing/continuation", "/api/v1/pricing/continuation/other"}) {
            for (HttpMethod method : new HttpMethod[] {HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST,
                    HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.OPTIONS}) {
                assertThat(status(MockMvcRequestBuilders.request(method, path).contentType(MediaType.APPLICATION_JSON)
                        .content("{}").header(HttpHeaders.AUTHORIZATION, refused))).as("%s %s", method, path).isEqualTo(403);
                assertThat(status(MockMvcRequestBuilders.request(method, path).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))).as("anon %s %s", method, path).isEqualTo(401);
            }
        }
        verifyNoInteractions(SERVICE);
    }

    /** Drift guard from the real handler mapping: the mapped route set equals the rule table. */
    @Test
    @DisplayName("drift guard: every mapped continuation route has a row in the rule table, and no row is stale")
    void everyMappedRouteHasARow() {
        RequestMappingHandlerMapping mappings = context.getBean(RequestMappingHandlerMapping.class);
        Set<String> mapped = new HashSet<>();
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            if (!entry.getValue().getBeanType().getPackageName().equals("com.opencrm.pricing.continuation")) {
                continue;
            }
            for (String pattern : entry.getKey().getPathPatternsCondition().getPatternValues()) {
                for (RequestMethod method : entry.getKey().getMethodsCondition().getMethods()) {
                    mapped.add(method + " " + pattern);
                }
            }
        }
        Set<String> table = new HashSet<>();
        RULES.forEach(r -> table.add(r.method() + " " + r.path()));
        assertThat(mapped).isNotEmpty().isEqualTo(table);
    }
}
