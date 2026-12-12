package com.opencrm.approval.controller;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.mapper.ApprovalRequestMapperImpl;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalMatrixService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cross-tenant and actor-role refusals on matrix submit and the approver inbox, through the real security chain.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalMatrixSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("Approval matrix submit and inbox refusals")
class ApprovalMatrixSecurityTest {

    private static final String ACTING_USER = TestTokens.oidOf("seller");
    private static final String OTHER_TENANT = "11111111-1111-4111-8111-111111111111";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalMatrixController.class, ApprovalMatrixService.class,
            ApprovalRequestMapperImpl.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        ApprovalMatrixRepository approvalMatrixRepository() {
            return Mockito.mock(ApprovalMatrixRepository.class);
        }

        @Bean
        ApprovalRequestRepository approvalRequestRepository() {
            return Mockito.mock(ApprovalRequestRepository.class);
        }

        @Bean
        OutboxEventPublisher outboxEventPublisher() {
            return Mockito.mock(OutboxEventPublisher.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ApprovalRequestRepository requests;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        Mockito.reset(requests);
    }

    @Test
    @DisplayName("submit for another tenant's quote is 404 and writes nothing")
    void submitCrossTenant() throws Exception {
        mvc.perform(post("/api/v1/approvals/matrix-submissions")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(OTHER_TENANT)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("a person cannot submit (SERVICE_CALLER_REQUIRED), and a service actor is not a person")
    void submitCallerNegatives() throws Exception {
        for (String role : new String[]{"Admin", "CPQ.User"}) {
            mvc.perform(post("/api/v1/approvals/matrix-submissions")
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("seller", role).bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(null)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("SERVICE_CALLER_REQUIRED"));
        }

        mvc.perform(post("/api/v1/approvals/matrix-submissions")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(null).replace(ACTING_USER, "service:quote-service")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_ACTING_USER"));
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("a Deal Desk caller cannot open the CFO inbox, and cannot ask for another tenant")
    void inboxRoleAndTenantNegatives() throws Exception {
        mvc.perform(get("/api/v1/approvals/inbox")
                        .param("tier", "CFO")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk", "DealDesk").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("APPROVER_ROLE_REQUIRED"));

        mvc.perform(get("/api/v1/approvals/inbox")
                        .param("tenantId", OTHER_TENANT)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk", "DealDesk").bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        mvc.perform(get("/api/v1/approvals/inbox")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("REQUESTER_MUST_BE_A_USER"));
    }

    @Test
    @DisplayName("DRG-998: authenticated missing-tenant returns 403 TENANT_REQUIRED across define, getById, and submit; anonymous stays 401; role runs first")
    void missingTenantReturns403ParityAcrossMatrixRoutes() throws Exception {
        String defineBody = """
                {"name":"route","rules":[{"breachType":"DISCOUNT_PERCENT","stepOrder":1,"stepMode":"SERIAL","approverRole":"DEAL_DESK"}]}
                """;
        // Anonymous stays 401
        mvc.perform(post("/api/v1/approvals/matrices").contentType(MediaType.APPLICATION_JSON).content(defineBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/approvals/matrices/1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/approvals/matrix-submissions").contentType(MediaType.APPLICATION_JSON).content(body(null)))
                .andExpect(status().isUnauthorized());

        // Role check runs before missing-tenant check
        String repNoTid = TestTokens.user("rep-no-tid", "CPQ.User").tenant("").bearer();
        mvc.perform(post("/api/v1/approvals/matrices")
                        .header(HttpHeaders.AUTHORIZATION, repNoTid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(defineBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MATRIX_ROLE_REQUIRED"));
        mvc.perform(get("/api/v1/approvals/matrices/1")
                        .header(HttpHeaders.AUTHORIZATION, repNoTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MATRIX_ROLE_REQUIRED"));
        mvc.perform(post("/api/v1/approvals/matrix-submissions")
                        .header(HttpHeaders.AUTHORIZATION, repNoTid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_CALLER_REQUIRED"));

        // Authorized caller without tid gets 403 TENANT_REQUIRED with exact inbox error shape
        String deskNoTid = TestTokens.user("desk-no-tid", "DealDesk").tenant("").bearer();
        mvc.perform(post("/api/v1/approvals/matrices")
                        .header(HttpHeaders.AUTHORIZATION, deskNoTid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(defineBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"))
                .andExpect(jsonPath("$.message").value("A tenant claim is required"));
        mvc.perform(get("/api/v1/approvals/matrices/1")
                        .header(HttpHeaders.AUTHORIZATION, deskNoTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"))
                .andExpect(jsonPath("$.message").value("A tenant claim is required"));

        String svcNoTid = TestTokens.service("quote-service", "Internal.Invoke").tenant("").bearer();
        mvc.perform(post("/api/v1/approvals/matrix-submissions")
                        .header(HttpHeaders.AUTHORIZATION, svcNoTid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"))
                .andExpect(jsonPath("$.message").value("A tenant claim is required"));
        verify(requests, never()).save(any());
    }

    private static String body(String tenantOverride) {
        String tenant = tenantOverride == null ? "00000000-0000-4000-8000-00000000c0de" : tenantOverride;
        return """
                {"quoteId":"42","quoteVersion":"7","verdict":"REQUIRES_APPROVAL","quoteTenantId":"%s",
                "actingUserId":"%s","breaches":[{"breachType":"DISCOUNT_PERCENT","amount":25000}]}
                """.formatted(tenant, ACTING_USER);
    }
}
