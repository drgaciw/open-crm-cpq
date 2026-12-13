package com.opencrm.approval.config;

import com.opencrm.approval.controller.ApprovalController;
import com.opencrm.approval.controller.ApprovalMatrixController;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapperImpl;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalHistoryService;
import com.opencrm.approval.service.ApprovalMatrixService;
import com.opencrm.approval.service.ApprovalService;
import com.opencrm.approval.service.IdempotentApprovalSubmission;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-980: both submit routes take only an allowlisted service identity holding Internal.Invoke, through the real
 * security chain with signed tokens. A person's token is refused before the body is read, a tenant mismatch is 404,
 * and the requester recorded is the person quote-service names.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalSubmitServiceOnlyTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.approvals.submitters.client-ids=quote-service"})
@DisplayName("approval submit routes are service-only")
class ApprovalSubmitServiceOnlyTest {

    private static final String OTHER_TENANT = "11111111-1111-4111-8111-111111111111";
    private static final String ACTING_USER = TestTokens.oidOf("seller");

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalRoutingRoleSecurityConfiguration.class,
            ApprovalController.class, ApprovalMatrixController.class, ApprovalService.class,
            ApprovalMatrixService.class, ApprovalRequestMapperImpl.class, GlobalExceptionHandler.class})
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

        @Bean
        ApprovalHistoryService approvalHistoryService() {
            return Mockito.mock(ApprovalHistoryService.class);
        }

        @Bean
        IdempotentApprovalSubmission idempotentApprovalSubmission() {
            return Mockito.mock(IdempotentApprovalSubmission.class);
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

    private static String legacyBody(String tenant) {
        return """
                {"quoteId":"42","tier":"DEAL_DESK","actingUserId":"%s","quoteTenantId":"%s",
                "requestedDiscount":99,"marginDelta":-50}
                """.formatted(ACTING_USER, tenant);
    }

    private static String matrixBody(String tenant) {
        return """
                {"quoteId":"42","quoteVersion":"7","verdict":"PASS","actingUserId":"%s","quoteTenantId":"%s"}
                """.formatted(ACTING_USER, tenant);
    }

    private static final String[][] ROUTES = {
            {"/api/v1/approvals", "legacy"}, {"/api/v1/approvals/matrix-submissions", "matrix"}};

    private static String body(String kind, String tenant) {
        return "legacy".equals(kind) ? legacyBody(tenant) : matrixBody(tenant);
    }

    @Test
    @DisplayName("a person's token is 403 on both routes, for every role, with a valid or an empty body")
    void usersAreRefused() throws Exception {
        for (String[] route : ROUTES) {
            for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
                for (String content : new String[]{body(route[1], TestTokens.TENANT), "{}"}) {
                    mvc.perform(post(route[0])
                                    .header(HttpHeaders.AUTHORIZATION, TestTokens.user("seller", role).bearer())
                                    .contentType(MediaType.APPLICATION_JSON).content(content))
                            .andExpect(status().isForbidden());
                }
            }
        }
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("a service without Internal.Invoke, and an Internal.Invoke service off the allowlist, are 403")
    void servicesOffTheAllowlistAreRefused() throws Exception {
        for (String[] route : ROUTES) {
            mvc.perform(post(route[0])
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service").bearer())
                            .contentType(MediaType.APPLICATION_JSON).content(body(route[1], TestTokens.TENANT)))
                    .andExpect(status().isForbidden());
            mvc.perform(post(route[0])
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.service("pricing-service", "Internal.Invoke").bearer())
                            .contentType(MediaType.APPLICATION_JSON).content(body(route[1], TestTokens.TENANT)))
                    .andExpect(status().isForbidden());
        }
        verify(requests, never()).save(any());
    }

    @Test
    void allowlistedSubmitterCannotUseAnUnattributedDevCommand() throws Exception {
        String emptyIdentity = """
                {"quoteId":"42","tier":"DEAL_DESK"}
                """;
        mvc.perform(post("/api/v1/approvals")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(emptyIdentity))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("a cross-tenant submit from the allowlisted service is 404 and writes nothing")
    void crossTenantIsNotFound() throws Exception {
        for (String[] route : ROUTES) {
            mvc.perform(post(route[0])
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.service("quote-service", "Internal.Invoke").bearer())
                            .contentType(MediaType.APPLICATION_JSON).content(body(route[1], OTHER_TENANT)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        }
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("trailing-slash forms of the submit paths are 403 for every caller, including the allowlisted service")
    void trailingSlashSubmitPathsAreRefused() throws Exception {
        String[] bearers = {TestTokens.user("seller", "CPQ.User").bearer(), TestTokens.user("seller", "CFO").bearer(),
                TestTokens.service("quote-service", "Internal.Invoke").bearer()};
        for (String path : new String[]{"/api/v1/approvals/", "/api/v1/approvals/matrix-submissions/",
                "/api/v1/approvals//", "/api/v1/approvals/matrix-submissions//"}) {
            for (String bearer : bearers) {
                mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, bearer)
                                .contentType(MediaType.APPLICATION_JSON).content(legacyBody(TestTokens.TENANT)))
                        .andExpect(status().isForbidden());
            }
        }
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("double-slash forms inside the path get the same decision as the plain path: a person is 403, "
            + "and nothing is written")
    void doubleSlashSubmitPathsAreRefusedForPeople() throws Exception {
        for (String path : new String[]{"/api/v1//approvals", "/api/v1/approvals//matrix-submissions",
                "/api/v1//approvals/matrix-submissions"}) {
            for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
                int status;
                try {
                    status = mvc.perform(post(path)
                                    .header(HttpHeaders.AUTHORIZATION, TestTokens.user("seller", role).bearer())
                                    .contentType(MediaType.APPLICATION_JSON).content(legacyBody(TestTokens.TENANT)))
                            .andReturn().getResponse().getStatus();
                } catch (org.springframework.security.web.firewall.RequestRejectedException rejected) {
                    status = 403; // refused by the servlet firewall before any rule: equally a refusal
                }
                assertEquals(403, status, role + " on " + path);
            }
        }
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("an acting user that is a service actor is refused")
    void serviceActingUserIsRefused() throws Exception {
        mvc.perform(post("/api/v1/approvals")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyBody(TestTokens.TENANT).replace(ACTING_USER, "service:quote-service")))
                .andExpect(status().isBadRequest());
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("the allowlisted service submits: requester is the acting user, tenant from the token, no caller figures")
    void serviceSubmitRecordsTheActingUser() throws Exception {
        when(requests.save(any(ApprovalRequest.class))).thenAnswer(call -> {
            ApprovalRequest row = call.getArgument(0);
            row.setId(1L);
            return row;
        });
        mvc.perform(post("/api/v1/approvals")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(legacyBody(TestTokens.TENANT)))
                .andExpect(status().isCreated());
        ArgumentCaptor<ApprovalRequest> saved = ArgumentCaptor.forClass(ApprovalRequest.class);
        verify(requests).save(saved.capture());
        assertEquals(ACTING_USER, saved.getValue().getRequesterId());
        assertEquals(TestTokens.TENANT, saved.getValue().getTenantId());
        assertNull(saved.getValue().getRequestedDiscount());
        assertNull(saved.getValue().getMarginDelta());
    }
}
