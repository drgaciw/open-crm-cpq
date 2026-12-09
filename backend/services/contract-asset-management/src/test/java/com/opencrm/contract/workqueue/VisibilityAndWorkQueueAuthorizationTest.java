package com.opencrm.contract.workqueue;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.visibility.ContractVisibilityAction;
import com.opencrm.contract.visibility.ContractVisibilityController;
import com.opencrm.contract.visibility.ContractVisibilityDtos.AuditVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.ContractOwnershipDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.EvaluateVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityService;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.QueueAssignmentResponse;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueListResponse;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = VisibilityAndWorkQueueAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-595 & DRG-597 RS256 RBAC & tid authorization tests")
class VisibilityAndWorkQueueAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DOC_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID LC_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private static final ContractVisibilityService VISIBILITY_SERVICE = mock(ContractVisibilityService.class);
    private static final LifecycleWorkQueueService WORK_QUEUE_SERVICE = mock(LifecycleWorkQueueService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @ComponentScan(
            basePackages = "com.opencrm.contract.visibility",
            useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(
                    type = FilterType.REGEX,
                    pattern = ".*ContractVisibilitySecurityConfiguration"))
    @Import({
            TestJwtDecoderConfiguration.class,
            LifecycleWorkQueueSecurityConfiguration.class,
            ContractVisibilityController.class,
            LifecycleWorkQueueController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean ContractVisibilityService contractVisibilityService() { return VISIBILITY_SERVICE; }
        @Bean LifecycleWorkQueueService lifecycleWorkQueueService() { return WORK_QUEUE_SERVICE; }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(VISIBILITY_SERVICE, WORK_QUEUE_SERVICE);
        when(VISIBILITY_SERVICE.evaluateAccess(any(), any(), any(), any()))
                .thenReturn(new EvaluateVisibilityResponse(CONTRACT_ID, ContractVisibilityAction.EDIT, true, "rep-1", false, 0));
        when(VISIBILITY_SERVICE.readAuditEvents(any(), any(), any()))
                .thenReturn(new AuditVisibilityResponse(CONTRACT_ID, true, List.of(), List.of(), 0));
        when(VISIBILITY_SERVICE.getOwnership(any(), any(), any()))
                .thenReturn(new ContractOwnershipDto(CONTRACT_ID, "rep-1", Instant.now(), false));
        when(VISIBILITY_SERVICE.assignOrTransferOwner(any(), any(), any(), any()))
                .thenReturn(new ContractOwnershipDto(CONTRACT_ID, "rep-2", Instant.now(), false));
        when(WORK_QUEUE_SERVICE.listQueue(any(), any(), any(), anyBoolean()))
                .thenReturn(new WorkQueueListResponse(WorkQueuePreset.RENEWALS, false, false, List.of()));
        when(WORK_QUEUE_SERVICE.updateAssignment(any(), any(), any(), any()))
                .thenReturn(new QueueAssignmentResponse(DOC_ID, LC_ID, "rep-1", LocalDate.of(2026, 7, 15), false));

        Filter springSecurityFilterChain = context.getBean("springSecurityFilterChain", Filter.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    @DisplayName("Anonymous caller receives 401 across DRG-595 and DRG-597 endpoints")
    void anonymousRejected() throws Exception {
        mvc.perform(post("/api/v1/contracts/{id}/visibility/evaluate", CONTRACT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"EDIT\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/contracts/{id}/visibility/audit", CONTRACT_ID))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/contracts/{id}/ownership", CONTRACT_ID))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/lifecycle-changes").param("queue", "RENEWALS"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/lifecycle-changes/{id}/assignment", DOC_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":\"rep-1\",\"dueOn\":\"2026-07-15\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Roleless RS256 token receives 403 across DRG-595 and DRG-597 endpoints")
    void rolelessTokenRejected() throws Exception {
        String token = TestTokens.user("nobody").tenant(TENANT_A.toString()).bearer();

        mvc.perform(post("/api/v1/contracts/{id}/visibility/evaluate", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"EDIT\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Missing tid claim fails closed with 403 TENANT_REQUIRED")
    void missingTenantClaimRejected() throws Exception {
        String token = TestTokens.user("rep-1", "CPQ.User").tenant("").bearer();

        mvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        mvc.perform(get("/api/v1/contracts/{id}/ownership", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"})
    @DisplayName("Existing 5 Entra commercial roles are admitted on DRG-595 & DRG-597 endpoints")
    void commercialRolesAllowed(String role) throws Exception {
        String token = TestTokens.user("user-" + role, role).tenant(TENANT_A.toString()).bearer();

        mvc.perform(post("/api/v1/contracts/{id}/visibility/evaluate", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"EDIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true));

        mvc.perform(get("/api/v1/contracts/{id}/visibility/audit", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.writes").value(0));

        mvc.perform(get("/api/v1/contracts/{id}/ownership", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk());

        mvc.perform(put("/api/v1/contracts/{id}/ownership", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerId\":\"rep-2\",\"reason\":\"handoff\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.copiedTable").value(false));

        mvc.perform(put("/api/v1/lifecycle-changes/{id}/assignment", DOC_ID)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":\"rep-1\",\"dueOn\":\"2026-07-15\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.copiedTable").value(false));
    }

    @Test
    @DisplayName("Unmapped DELETE methods on ownership and lifecycle-changes are gated to Admin catch-all (403 for CPQ.User)")
    void unmappedMethodsGatedToAdmin() throws Exception {
        String cpqUser = TestTokens.user("rep-1", "CPQ.User").tenant(TENANT_A.toString()).bearer();

        mvc.perform(delete("/api/v1/contracts/{id}/ownership", CONTRACT_ID)
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());

        mvc.perform(delete("/api/v1/lifecycle-changes/{id}/assignment", DOC_ID)
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());
    }
}
