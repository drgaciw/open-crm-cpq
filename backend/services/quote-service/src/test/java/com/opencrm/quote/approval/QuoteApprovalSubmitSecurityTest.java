package com.opencrm.quote.approval;

import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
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
        @Bean
        ApprovalService approvalService() {
            return APPROVALS;
        }

        @Bean
        ApprovalMatrixBff approvalMatrixBff() {
            return new ApprovalMatrixBff(QUOTES, Mockito.mock(ApprovalRoutingClient.class),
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
    @DisplayName("a seller or tier role passes the chain; another tenant's quote is 404 on the matrix route")
    void allowedRolesReachTheHandlerAndOtherTenantsAre404() throws Exception {
        when(QUOTES.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenReturn(Optional.empty());
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            org.junit.jupiter.api.Assertions.assertEquals(404,
                    call(MATRIX, TestTokens.user("bob", role).tenant(OTHER_TENANT).bearer(), "{}"), role);
        }
    }
}
