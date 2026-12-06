package com.opencrm.approval.controller;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.mapper.ApprovalRequestMapperImpl;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalHistoryService;
import com.opencrm.approval.service.ApprovalService;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-986: escalate through the real security chain, scoped to the token's tenant. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalEscalateTenantSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-986: approval escalate is tenant scoped")
class ApprovalEscalateTenantSecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalController.class, ApprovalService.class,
            ApprovalRequestMapperImpl.class, GlobalExceptionHandler.class})
    static class App {

        @Bean
        com.opencrm.approval.service.IdempotentApprovalSubmission idempotentSubmission() {
            return Mockito.mock(com.opencrm.approval.service.IdempotentApprovalSubmission.class);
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
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ApprovalRequestRepository repository;
    @Autowired
    private OutboxEventPublisher outbox;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(repository, outbox);
        ApprovalRequest overdue = ApprovalRequest.builder()
                .quoteId("1001").approvalType(ApprovalType.QUOTE).status(ApprovalStatus.PENDING)
                .requestedDiscount(BigDecimal.TEN).requesterId(TestTokens.oidOf("rep-1"))
                .submittedAt(Instant.now().minusSeconds(7200)).approvalTier("DEAL_DESK")
                .escalationPath("DEAL_DESK,SALES_VP,CFO").slaDeadline(Instant.now().minusSeconds(60)).build();
        overdue.setId(9002L);
        overdue.setTenantId(TestTokens.TENANT);
        when(repository.findById(9002L)).thenReturn(Optional.of(overdue));
        when(repository.save(any(ApprovalRequest.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    @DisplayName("approval-routing escalate: an approval of another tenant is 404, nothing saved, no event published")
    void otherTenantIsNotFound() throws Exception {
        mvc.perform(post("/api/v1/approvals/9002/escalate")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("desk-b", "DealDesk").tenant("tenant-b").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        verify(repository, never()).save(any());
        verify(outbox, never()).publish(anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("approval-routing escalate: a caller without an approver role gets 403 and nothing is saved")
    void noApproverRoleIsForbidden() throws Exception {
        mvc.perform(post("/api/v1/approvals/9002/escalate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-2", "CPQ.User").bearer()))
                .andExpect(status().isForbidden());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("approval-routing escalate: an approval of the caller's own tenant moves to the next tier")
    void sameTenantEscalates() throws Exception {
        mvc.perform(post("/api/v1/approvals/9002/escalate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalTier").value("SALES_VP"));
        verify(repository).save(any(ApprovalRequest.class));
    }

    @Test
    @DisplayName("approval-routing escalate: another tenant's approval and an unknown id answer the same status and body")
    void otherTenantMatchesUnknownId() throws Exception {
        String bearer = TestTokens.user("desk-b", "DealDesk").tenant("tenant-b").bearer();
        String foreign = mvc.perform(post("/api/v1/approvals/9002/escalate")
                        .header(HttpHeaders.AUTHORIZATION, bearer).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String unknown = mvc.perform(post("/api/v1/approvals/9003/escalate")
                        .header(HttpHeaders.AUTHORIZATION, bearer).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertThat(withoutTimestamp(foreign.replace("9002", "ID"))).isEqualTo(withoutTimestamp(unknown.replace("9003", "ID")));
    }

    private static String withoutTimestamp(String body) {
        return body.replaceAll("\"timestamp\":\"[^\"]*\"", "");
    }

    @Test
    @DisplayName("approval-routing escalate: a token without a tenant is refused with 403 and nothing is saved")
    void missingTenantIsForbidden() throws Exception {
        mvc.perform(post("/api/v1/approvals/9002/escalate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-x", "DealDesk").tenant("").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        verify(repository, never()).save(any());
        verify(outbox, never()).publish(anyString(), anyString(), any(), any());
    }
}
