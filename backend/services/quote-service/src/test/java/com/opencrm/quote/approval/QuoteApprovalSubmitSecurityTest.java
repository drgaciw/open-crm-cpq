package com.opencrm.quote.approval;

import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.quote.QuoteRepository;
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
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-980: approval-routing no longer sees the seller's role on submit, so quote-service's two submit routes must
 * require it themselves, in the filter chain (before the body is bound). Role missing is 403; another tenant's quote
 * is 404. Real chain, signed tokens.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteApprovalSubmitSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("quote approval submit routes: role in the chain, tenant in the lookup")
class QuoteApprovalSubmitSecurityTest {

    private static final String LEGACY = "/api/v1/quotes/9/approvals";
    private static final String MATRIX = "/api/v1/quotes/9/approvals/matrix";
    private static final String OTHER_TENANT = "11111111-1111-4111-8111-111111111111";

    private static final QuoteRepository QUOTES = Mockito.mock(QuoteRepository.class);
    private static final ApprovalService APPROVALS = Mockito.mock(ApprovalService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, ApprovalController.class,
            ApprovalMatrixController.class})
    static class App {
        @Bean QuotePoolPricing poolPricing() { return Mockito.mock(QuotePoolPricing.class); }
        @Bean
        ApprovalService approvalService() {
            return APPROVALS;
        }

        @Bean
        ApprovalMatrixBff approvalMatrixBff() {
            return new ApprovalMatrixBff(
                    org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                    QUOTES, Mockito.mock(ApprovalRoutingClient.class),
                    Mockito.mock(com.opencrm.quote.approval.QuotePolicyEvaluation.class));
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        Mockito.reset(QUOTES, APPROVALS);
    }

    private int call(String path, String bearer, String body) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("a token without a seller or tier role is 403 on both routes, even with an empty body")
    void roleMissingIs403() throws Exception {
        for (String role : new String[]{"Admin", "InstalledBase.Read", "NotARealRole"}) {
            String bearer = TestTokens.user("bob", role).bearer();
            org.junit.jupiter.api.Assertions.assertEquals(403, call(LEGACY, bearer, "{}"), role + " legacy");
            org.junit.jupiter.api.Assertions.assertEquals(403, call(MATRIX, bearer, "{}"), role + " matrix");
        }
        org.junit.jupiter.api.Assertions.assertEquals(403, call(LEGACY, TestTokens.user("bob").bearer(), "{}"));
        org.junit.jupiter.api.Assertions.assertEquals(403, call(MATRIX, TestTokens.user("bob").bearer(), "{}"));
        org.junit.jupiter.api.Assertions.assertEquals(401, call(MATRIX, null, "{}"));
        verify(APPROVALS, never()).submitForApproval(any(), any());
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("CPQ.User passes the chain and the legacy route answers 201")
    void cpqUserSubmitIs201() throws Exception {
        when(APPROVALS.submitForApproval(any(), any())).thenReturn(new ApprovalRequestDto());
        org.junit.jupiter.api.Assertions.assertEquals(201, call(LEGACY, TestTokens.user("bob", "CPQ.User").bearer(),
                "{\"tier\":\"DEAL_DESK\",\"expectedVersion\":1}"));
        verify(APPROVALS).submitForApproval(any(), any());
    }

    @Test
    @DisplayName("DRG-1004: POST /api/v1/quotes/{id}/approvals accepts { expectedVersion } without tier for server-side derivation")
    void submitWithoutClientTierIs201() throws Exception {
        when(APPROVALS.submitForApproval(any(), any())).thenReturn(
                ApprovalRequestDto.builder().id(99L).quoteId(9L).tier(ApprovalTier.SALES_VP).status(ApprovalStatus.PENDING).build());
        org.junit.jupiter.api.Assertions.assertEquals(201, call(LEGACY, TestTokens.user("bob", "CPQ.User").bearer(),
                "{\"expectedVersion\":3}"));
        var captor = org.mockito.ArgumentCaptor.forClass(ApprovalSubmitRequest.class);
        verify(APPROVALS).submitForApproval(org.mockito.ArgumentMatchers.eq(9L), captor.capture());
        org.junit.jupiter.api.Assertions.assertNull(captor.getValue().getTier());
        org.junit.jupiter.api.Assertions.assertEquals(3L, captor.getValue().getExpectedVersion());
    }

    @Test
    @DisplayName("a service token has no seller role: 403 on both routes")
    void serviceTokenIs403() throws Exception {
        String bearer = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        org.junit.jupiter.api.Assertions.assertEquals(403, call(LEGACY, bearer, "{}"));
        org.junit.jupiter.api.Assertions.assertEquals(403, call(MATRIX, bearer, "{}"));
    }

    @Test
    @DisplayName("route inventory: every POST that can reach approval-routing's submit is one of the two guarded paths")
    void everySubmitRouteIsGuarded() {
        var mapping = context.getBean(org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        java.util.Set<String> submitting = new java.util.TreeSet<>();
        mapping.getHandlerMethods().forEach((info, method) -> {
            boolean post = info.getMethodsCondition().getMethods()
                    .contains(org.springframework.web.bind.annotation.RequestMethod.POST);
            var patterns = info.getPathPatternsCondition() == null ? java.util.Set.<String>of()
                    : info.getPathPatternsCondition().getPatternValues();
            if (post && method.getBeanType().getName().startsWith("com.opencrm.quote.approval")) {
                for (String pattern : patterns) {
                    if (pattern.endsWith("/approvals") || pattern.endsWith("/approvals/matrix")) {
                        submitting.add(pattern);
                    }
                }
            }
        });
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Set.of("/api/v1/quotes/{quoteId}/approvals", "/api/v1/quotes/{quoteId}/approvals/matrix"),
                submitting, "a new approval submit route must be added to QuoteApprovalSubmitAuthorization");
    }

    @Test
    @DisplayName("any other POST under a quote's approvals, and the slashed forms of the submit paths, is 403 for every "
            + "seller and tier role, and reaches nothing")
    void otherApprovalPostsAreRefused() throws Exception {
        String[] paths = {LEGACY + "/", MATRIX + "/", LEGACY + "//", LEGACY + "/matrix/extra", LEGACY + "/other",
                "/api/v1/quotes/9/approvals/12/other"};
        for (String path : paths) {
            for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
                org.junit.jupiter.api.Assertions.assertEquals(403,
                        call(path, TestTokens.user("bob", role).bearer(), "{\"tier\":\"DEAL_DESK\",\"expectedVersion\":1}"),
                        role + " on " + path);
            }
            org.junit.jupiter.api.Assertions.assertEquals(403,
                    call(path, TestTokens.service("quote-service", "Internal.Invoke").bearer(), "{}"), "service on " + path);
            org.junit.jupiter.api.Assertions.assertEquals(401, call(path, null, "{}"), "anonymous on " + path);
        }
        verify(APPROVALS, never()).submitForApproval(any(), any());
        verify(APPROVALS, never()).addCaseComment(any(), any(), any());
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("double-slash forms of the submit paths get the same decision as the plain path: no role is 403")
    void doubleSlashFormsAreRefusedWithoutARole() throws Exception {
        for (String path : new String[]{"/api/v1//quotes/9/approvals", "/api/v1/quotes//9/approvals/matrix"}) {
            int status;
            try {
                status = call(path, TestTokens.user("bob", "Admin").bearer(), "{}");
            } catch (org.springframework.security.web.firewall.RequestRejectedException rejected) {
                status = 403; // refused by the servlet firewall before any rule
            }
            org.junit.jupiter.api.Assertions.assertEquals(403, status, path);
        }
        verify(APPROVALS, never()).submitForApproval(any(), any());
    }

    @Test
    @DisplayName("the only POSTs under a quote's approvals are the two submits and the case comment, which keeps its access")
    void commentRouteIsTheOnlyOtherPostAndIsUnchanged() throws Exception {
        var mapping = context.getBean(org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        java.util.Set<String> posts = new java.util.TreeSet<>();
        mapping.getHandlerMethods().forEach((info, _) -> {
            if (info.getMethodsCondition().getMethods().contains(org.springframework.web.bind.annotation.RequestMethod.POST)
                    && info.getPathPatternsCondition() != null) {
                for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                    if (pattern.matches("/api/v1/quotes/\\{quoteId}/approvals(/.*)?")) {
                        posts.add(pattern);
                    }
                }
            }
        });
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Set.of("/api/v1/quotes/{quoteId}/approvals",
                "/api/v1/quotes/{quoteId}/approvals/matrix", "/api/v1/quotes/{quoteId}/approvals/{approvalId}/comments"),
                posts, "a new POST under a quote's approvals needs an explicit rule in QuoteApprovalSubmitAuthorization");

        String comment = "/api/v1/quotes/9/approvals/12/comments";
        org.junit.jupiter.api.Assertions.assertEquals(401, call(comment, null, "{\"body\":\"ok\"}"));
        org.junit.jupiter.api.Assertions.assertEquals(201,
                call(comment, TestTokens.user("bob", "DealDesk").bearer(), "{\"body\":\"ok\"}"));
    }

    @Test
    @DisplayName("a seller or tier role passes the chain; another tenant's quote is 404 on the matrix route")
    void allowedRolesReachTheHandlerAndOtherTenantsAre404() throws Exception {
        when(QUOTES.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenReturn(Optional.empty());
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            org.junit.jupiter.api.Assertions.assertEquals(404,
                    call(MATRIX, TestTokens.user("bob", role).tenant(OTHER_TENANT).bearer(), "{}"), role);
        }
    }

    @Test
    @DisplayName("DRG-998: authenticated seller without tid gets 403 TENANT_REQUIRED; anonymous stays 401; role check runs first")
    void missingTenantReturns403TenantRequiredWhileAnonymousIs401AndRoleRunsFirst() throws Exception {
        mvc.perform(post(MATRIX).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        // Role check runs before tenant check: Admin without tid is stopped in filter chain (no TENANT_REQUIRED body)
        mvc.perform(post(MATRIX)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").tenant("").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // Allowed seller role without tid reaches BFF and gets 403 TENANT_REQUIRED (parity with DRG-993)
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            mvc.perform(post(MATRIX)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", role).tenant("").bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"))
                    .andExpect(jsonPath("$.message").value("A tenant claim is required"));
        }
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }
}
