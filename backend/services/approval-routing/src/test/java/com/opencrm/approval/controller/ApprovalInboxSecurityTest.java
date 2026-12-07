package com.opencrm.approval.controller;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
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
import org.springframework.context.annotation.ComponentScan;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Approver inbox through the real security chain: role, tenant and token checks over HTTP. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalInboxSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("approver inbox route: role, tenant and token checks over HTTP")
class ApprovalInboxSecurityTest {

    private static final String INBOX = "/api/v1/approvals/inbox";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalMatrixController.class, ApprovalMatrixService.class,
            ApprovalRequestMapperImpl.class, GlobalExceptionHandler.class})
    @ComponentScan(basePackages = "com.opencrm.approval.config", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {

        @Bean
        ApprovalRequestRepository approvalRequestRepository() {
            return Mockito.mock(ApprovalRequestRepository.class);
        }

        @Bean
        ApprovalMatrixRepository approvalMatrixRepository() {
            return Mockito.mock(ApprovalMatrixRepository.class);
        }

        @Bean
        OutboxEventPublisher outboxEventPublisher() {
            return Mockito.mock(OutboxEventPublisher.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ApprovalRequestRepository repository;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(repository);
        when(repository.findPendingVisibleToTenant(anyString())).thenAnswer(call -> {
            String tenant = call.getArgument(0);
            return rows().stream().filter(r -> r.getTenantId() == null || r.getTenantId().equals(tenant)).toList();
        });
    }

    private static List<ApprovalRequest> rows() {
        return List.of(
                row(1L, "DEAL_DESK", TestTokens.TENANT),
                row(2L, "SALES_VP", TestTokens.TENANT),
                row(3L, "DEAL_DESK", "tenant-b"),
                row(4L, "DEAL_DESK", null));
    }

    private static ApprovalRequest row(long id, String tier, String tenant) {
        ApprovalRequest request = ApprovalRequest.builder()
                .quoteId("Q-" + id).approvalType(ApprovalType.QUOTE).status(ApprovalStatus.PENDING)
                .requestedDiscount(BigDecimal.TEN).requesterId(TestTokens.oidOf("rep-1"))
                .submittedAt(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(id)).approvalTier(tier).build();
        request.setId(id);
        request.setTenantId(tenant);
        return request;
    }

    @Test
    @DisplayName("inbox: a deal-desk caller sees only the pending rows of their own tenant and tier")
    void roleHolderSeesOwnTenantAndTierOnly() throws Exception {
        mvc.perform(get(INBOX).header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(1));
    }

    @Test
    @DisplayName("inbox: a caller of another tenant sees none of the first tenant's rows")
    void otherTenantSeesNoneOfTheFirstTenantsRows() throws Exception {
        mvc.perform(get(INBOX).header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("desk-b", "DealDesk").tenant("tenant-b").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(3));
    }

    @Test
    @DisplayName("inbox: a tenantId parameter that is not the token's tenant is 404")
    void foreignTenantParameterIsNotFound() throws Exception {
        mvc.perform(get(INBOX).param("tenantId", "tenant-b")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("inbox: asking for a tier the caller does not hold is 403")
    void tierNotHeldIsForbidden() throws Exception {
        mvc.perform(get(INBOX).param("tier", "CFO")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("APPROVER_ROLE_REQUIRED"));
    }

    @Test
    @DisplayName("inbox: a caller without an approver role is 403 and nothing is read")
    void noApproverRoleIsForbidden() throws Exception {
        mvc.perform(get(INBOX).header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-2", "CPQ.User").bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("inbox: tier-gated requests without the tier role are 403 and nothing is read")
    void tierGatedRequestsAreForbidden() throws Exception {
        for (String tier : new String[] {null, "CFO", "DEAL_DESK"}) {
            var request = get(INBOX);
            if (tier != null) {
                request = request.param("tier", tier);
            }
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-2", "CPQ.User").bearer()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(INBOX).param("tier", "CFO")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("inbox: a caller without an approver role and a foreign tenant parameter gets 403, never 404")
    void roleIsCheckedBeforeTenantParameter() throws Exception {
        mvc.perform(get(INBOX).param("tenantId", "tenant-b")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-2", "CPQ.User").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("inbox: no token is 401 and nothing is read")
    void noTokenIsUnauthorized() throws Exception {
        mvc.perform(get(INBOX)).andExpect(status().isUnauthorized());
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("inbox: a token without a tenant claim is refused with 403 TENANT_REQUIRED and nothing is read")
    void missingTenantIsForbidden() throws Exception {
        mvc.perform(get(INBOX).header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("desk-x", "DealDesk").tenant("").bearer())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        verifyNoInteractions(repository);
    }
}
