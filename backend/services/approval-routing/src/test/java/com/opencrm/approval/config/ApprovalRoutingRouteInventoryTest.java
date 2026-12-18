package com.opencrm.approval.config;

import com.opencrm.approval.analytics.ApprovalAnalyticsController;
import com.opencrm.approval.analytics.ApprovalAnalyticsService;
import com.opencrm.approval.controller.ApprovalController;
import com.opencrm.approval.controller.ApprovalMatrixController;
import com.opencrm.approval.controller.CommercialPolicyController;
import com.opencrm.approval.controller.InternalApprovalVerificationController;
import com.opencrm.approval.controller.PolicyExceptionController;
import com.opencrm.approval.inbox.DecisionInboxController;
import com.opencrm.approval.inbox.DecisionInboxService;
import com.opencrm.approval.pooling.PoolApprovalController;
import com.opencrm.approval.service.ApprovalHistoryService;
import com.opencrm.approval.service.ApprovalMatrixService;
import com.opencrm.approval.service.ApprovalRefVerificationService;
import com.opencrm.approval.service.ApprovalService;
import com.opencrm.approval.service.CommercialPolicyService;
import com.opencrm.approval.service.IdempotentApprovalSubmission;
import com.opencrm.approval.service.PolicyExceptionService;
import com.opencrm.approval.service.QuotePolicyEvaluationService;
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
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * DRG-960 route-drift guard. The route inventory comes from {@link RequestMappingHandlerMapping#getHandlerMethods()}
 * in a real application context with the real controllers and the real security chain, so a route added to any
 * controller, with any path style, fails here until it has a role rule and an entry in the role test.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalRoutingRouteInventoryTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.approvals.submitters.client-ids=quote-service"})
@DisplayName("approval-routing route inventory")
class ApprovalRoutingRouteInventoryTest {

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ApprovalController.class, ApprovalMatrixController.class,
            CommercialPolicyController.class, PolicyExceptionController.class,
            InternalApprovalVerificationController.class, ApprovalAnalyticsController.class,
            DecisionInboxController.class, PoolApprovalController.class})
    @ComponentScan(basePackages = "com.opencrm.approval", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean ApprovalService approvalService() { return Mockito.mock(ApprovalService.class); }
        @Bean ApprovalHistoryService approvalHistoryService() { return Mockito.mock(ApprovalHistoryService.class); }
        @Bean IdempotentApprovalSubmission idempotentApprovalSubmission() { return Mockito.mock(IdempotentApprovalSubmission.class); }
        @Bean ApprovalMatrixService approvalMatrixService() { return Mockito.mock(ApprovalMatrixService.class); }
        @Bean CommercialPolicyService commercialPolicyService() { return Mockito.mock(CommercialPolicyService.class); }
        @Bean QuotePolicyEvaluationService quotePolicyEvaluationService() { return Mockito.mock(QuotePolicyEvaluationService.class); }
        @Bean PolicyExceptionService policyExceptionService() { return Mockito.mock(PolicyExceptionService.class); }
        @Bean ApprovalRefVerificationService approvalRefVerificationService() { return Mockito.mock(ApprovalRefVerificationService.class); }
        @Bean ApprovalAnalyticsService approvalAnalyticsService() { return Mockito.mock(ApprovalAnalyticsService.class); }
        @Bean DecisionInboxService decisionInboxService() { return Mockito.mock(DecisionInboxService.class); }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private Set<String> mappedRoutes() {
        Set<String> routes = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<String> patterns = info.getPathPatternsCondition() == null
                    ? Set.of() : info.getPathPatternsCondition().getPatternValues();
            var methods = info.getMethodsCondition().getMethods();
            assertTrue(!methods.isEmpty(), "a handler with no declared method cannot be checked: " + info);
            for (String pattern : patterns) {
                for (var method : methods) {
                    routes.add(method.name() + " " + pattern.replaceAll("\\{[^}]+}", "1"));
                }
            }
        }
        return routes;
    }

    private int status(String methodAndPath, String bearer) throws Exception {
        String[] parts = methodAndPath.split(" ", 2);
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1])
                .contentType("application/json").content("{}");
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        try {
            return mvc.perform(request).andReturn().getResponse().getStatus();
        } catch (jakarta.servlet.ServletException ex) {
            return -1;
        }
    }

    @Test
    void allowlistedQuoteAppReceivesTheRankedPoolDecision() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/approvals/internal/pool-evaluation")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType("application/json").content("""
                        {"pricingState":"PENDING","pricingTier":"CFO","reasons":["MARGIN_GUIDANCE_BREACH"]}
                        """))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.verdict").value("REQUIRES_APPROVAL"))
                .andExpect(jsonPath("$.data.requiredTiers[0]").value("DEAL_DESK"))
                .andExpect(jsonPath("$.data.requiredTiers[1]").value("CFO"));
    }

    @Test
    @DisplayName("every mapped route is in the role test inventory, and no route is missing from the application")
    void inventoryIsExact() {
        Set<String> undeclared = new TreeSet<>(mappedRoutes());
        undeclared.removeAll(ApprovalRoutingRoleSecurityTest.declaredRoutes());
        assertEquals(Set.of(), undeclared, "mapped routes with no entry in the role test");
        assertTrue(mappedRoutes().size() >= 20, "route discovery found " + mappedRoutes().size());
        assertEquals(0, context.getBeansOfType(RouterFunction.class).size(),
                "functional routes cannot be enumerated here; add them to the inventory first");
    }

    @Test
    @DisplayName("every mapped route refuses anonymous (401) and a token with no app role (403)")
    void everyMappedRouteIsGated() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String route : mappedRoutes()) {
            assertEquals(401, status(route, null), "anonymous on " + route);
            assertEquals(403, status(route, noRole), "no role on " + route);
        }
    }
}
