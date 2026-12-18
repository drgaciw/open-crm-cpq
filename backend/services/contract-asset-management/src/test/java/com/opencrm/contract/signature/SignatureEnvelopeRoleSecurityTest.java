package com.opencrm.contract.signature;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.ActiveProfiles;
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
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-959 (AC-3) role matrix for envelope send, void and get, through the real {@code libs/security} chain with signed
 * tokens: anonymous is 401, a role outside the set is 403 and reaches no service, a token without a tenant is 403
 * {@code TENANT_REQUIRED} and reaches no service. The webhook route is not in this matrix (see
 * {@code SignatureWebhookSecurityTest}).
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ActiveProfiles("test")
@ContextConfiguration(classes = SignatureEnvelopeRoleSecurityTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
class SignatureEnvelopeRoleSecurityTest {

    private static final String[] ALL_ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin",
            "InstalledBase.Read", "Internal.Invoke", "Legal", "NotARealRole"};
    private static final Set<String> COMMERCIAL = Set.of("CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin");
    private static final Set<String> TIERS = Set.of("DealDesk", "SalesVP", "CFO", "Admin");

    private static final SignatureCoordinationService COORDINATION = Mockito.mock(SignatureCoordinationService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, SignatureEnvelopeController.class,
            SignatureEnvelopeWebhookController.class, SignatureEnvelopeRoleConfiguration.class,
            GlobalExceptionHandler.class})
    static class App {
        @Bean SignatureCoordinationService coordinationService() { return COORDINATION; }
        @Bean SignatureEnvelopeRepository envelopeRepository() { return Mockito.mock(SignatureEnvelopeRepository.class); }
        @Bean com.opencrm.contract.signature.acl.StubESignatureProviderAdapter stubAdapter() {
            return new com.opencrm.contract.signature.acl.StubESignatureProviderAdapter();
        }
        @Bean SignatureEnvelopeMapper mapper() { return Mockito.mock(SignatureEnvelopeMapper.class); }
    }

    private record Route(String name, HttpMethod method, String path, Set<String> allowed) {
        MockHttpServletRequestBuilder request() {
            MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.request(method, path)
                    .contentType(MediaType.APPLICATION_JSON);
            if (path.endsWith("/void")) {
                return builder.content("{\"reason\":\"superseded\"}");
            }
            return method == HttpMethod.POST ? builder.content("""
                    {"aggregateType":"ContractDocument","aggregateId":"doc-1","documentTitle":"MSA",
                     "signers":[{"signerRef":"s-1","name":"Ada","email":"ada@example.com"}]}""") : builder;
        }
    }

    private static final String ENVELOPE = "/api/v1/signature-envelopes/" + UUID.randomUUID();
    private static final List<Route> ROUTES = List.of(
            new Route("send", HttpMethod.POST, "/api/v1/signature-envelopes", COMMERCIAL),
            new Route("get", HttpMethod.GET, ENVELOPE, COMMERCIAL),
            new Route("void", HttpMethod.POST, ENVELOPE + "/void", TIERS));

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        Mockito.reset(COORDINATION);
        when(COORDINATION.sendForSignature(any(), any(), any(), any(), any())).thenReturn(new SignatureEnvelope());
        when(COORDINATION.voidEnvelope(any(), any(), any())).thenReturn(new SignatureEnvelope());
        when(COORDINATION.getEnvelopeStatus(any(), any())).thenReturn(new SignatureEnvelope());
    }

    @Test
    void anonymousIsUnauthorizedOnEveryRoute() throws Exception {
        for (Route route : ROUTES) {
            assertThat(status(route.request())).as(route.name()).isEqualTo(401);
        }
        verifyNoInteractions(COORDINATION);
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

    /** A refused caller reaches no service, so nothing is read, sent to the provider or voided. */
    @Test
    void aRefusedCallerReachesNoService() throws Exception {
        for (Route route : ROUTES) {
            status(route.request().header(HttpHeaders.AUTHORIZATION, TestTokens.user("caller", "NotARealRole").bearer()));
        }
        // CPQ.User passes get and send but is refused on void.
        status(ROUTES.get(2).request().header(HttpHeaders.AUTHORIZATION, TestTokens.user("caller", "CPQ.User").bearer()));
        verifyNoInteractions(COORDINATION);
    }

    @Test
    void aTokenWithoutATenantIsForbiddenWithTenantRequiredAndReachesNoService() throws Exception {
        for (String tid : new String[] {"", "not-a-guid"}) {
            for (Route route : ROUTES) {
                String bearer = TestTokens.user("caller", "Admin").tenant(tid).bearer();
                var result = mvc.perform(route.request().header(HttpHeaders.AUTHORIZATION, bearer)).andReturn().getResponse();
                assertThat(result.getStatus()).as("%s tid=%s", route.name(), tid).isEqualTo(403);
                assertThat(result.getContentAsString()).as(route.name()).contains("TENANT_REQUIRED");
            }
        }
        verifyNoInteractions(COORDINATION);
    }

    /** A method-specific rule would let other verbs through: every verb and trailing-slash form is refused alike. */
    @Test
    void otherMethodsAndTrailingSlashAreRefusedForARefusedCaller() throws Exception {
        String bearer = TestTokens.user("caller", "NotARealRole").bearer();
        String[] paths = {"/api/v1/signature-envelopes", "/api/v1/signature-envelopes/",
                ENVELOPE, ENVELOPE + "/", ENVELOPE + "/void", ENVELOPE + "/void/"};
        for (String path : paths) {
            for (HttpMethod method : new HttpMethod[] {HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST,
                    HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.OPTIONS}) {
                assertThat(status(MockMvcRequestBuilders.request(method, path)
                        .contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header(HttpHeaders.AUTHORIZATION, bearer))).as("%s %s", method, path).isEqualTo(403);
                assertThat(status(MockMvcRequestBuilders.request(method, path)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))).as("anon %s %s", method, path)
                        .isEqualTo(401);
            }
        }
        verifyNoInteractions(COORDINATION);
    }

    /** CPQ.User may send and read but never void, whatever the verb or a trailing slash. */
    @Test
    void voidStaysTierOnlyForEveryVerb() throws Exception {
        String bearer = TestTokens.user("caller", "CPQ.User").bearer();
        for (String path : new String[] {ENVELOPE + "/void", ENVELOPE + "/void/"}) {
            for (HttpMethod method : new HttpMethod[] {HttpMethod.POST, HttpMethod.PUT, HttpMethod.HEAD, HttpMethod.GET}) {
                assertThat(status(MockMvcRequestBuilders.request(method, path)
                        .contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header(HttpHeaders.AUTHORIZATION, bearer))).as("%s %s", method, path).isEqualTo(403);
            }
        }
        verifyNoInteractions(COORDINATION);
    }

    /**
     * Drift guard: every request mapping the controller declares is refused for a caller without a role, so a new
     * envelope route cannot ship without a role rule (the chain default would otherwise only require a token).
     */
    @Test
    void everyControllerMappingHasARoleRule() throws Exception {
        RequestMappingHandlerMapping mappings = context.getBean(RequestMappingHandlerMapping.class);
        int seen = 0;
        int webhooks = 0;
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            if (!entry.getValue().getBeanType().getPackageName().equals("com.opencrm.contract.signature")) {
                continue;
            }
            for (String pattern : entry.getKey().getPathPatternsCondition().getPatternValues()) {
                if (pattern.contains("/webhooks/")) {
                    // Provider webhook: a service route gated by Internal.Invoke in its own rule (#1274), not here.
                    webhooks++;
                    continue;
                }
                String path = pattern.replaceAll("\\{[^/}]+}", UUID.randomUUID().toString());
                for (RequestMethod method : entry.getKey().getMethodsCondition().getMethods()) {
                    assertThat(status(MockMvcRequestBuilders.request(HttpMethod.valueOf(method.name()), path)
                            .contentType(MediaType.APPLICATION_JSON).content("{}")
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("caller", "NotARealRole").bearer())))
                            .as("%s %s", method, pattern).isEqualTo(403);
                    seen++;
                }
            }
        }
        assertThat(seen).as("user-route mappings checked").isEqualTo(ROUTES.size());
        assertThat(webhooks).as("webhook mappings recognised as covered elsewhere").isEqualTo(1);
        verifyNoInteractions(COORDINATION);
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }
}
