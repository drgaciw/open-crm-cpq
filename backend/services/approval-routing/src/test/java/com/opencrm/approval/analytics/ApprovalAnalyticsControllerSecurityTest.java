package com.opencrm.approval.analytics;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.PolicyException;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.PolicyExceptionRepository;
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
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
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
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalAnalyticsControllerSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-501 & DRG-504 analytics HTTP security, tenant scoping, and CSV export")
class ApprovalAnalyticsControllerSecurityTest {

    private static final String SLA_PATH = "/api/v1/approvals/analytics/sla-metrics";
    private static final String COMPLIANCE_PATH = "/api/v1/approvals/analytics/policy-compliance";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalAnalyticsController.class, ApprovalAnalyticsService.class,
            GlobalExceptionHandler.class})
    @ComponentScan(basePackages = "com.opencrm.approval.config", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        ApprovalRequestRepository approvalRequestRepository() {
            return Mockito.mock(ApprovalRequestRepository.class);
        }

        @Bean
        PolicyExceptionRepository policyExceptionRepository() {
            return Mockito.mock(PolicyExceptionRepository.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ApprovalRequestRepository approvalRequestRepository;
    @Autowired
    private PolicyExceptionRepository policyExceptionRepository;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(approvalRequestRepository);
        reset(policyExceptionRepository);
    }

    @Test
    @DisplayName("anonymous receives 401 and unauthorized roles receive 403 without touching repositories")
    void anonymous401AndWrongRole403() throws Exception {
        for (String path : List.of(SLA_PATH, COMPLIANCE_PATH)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-1", "CPQ.User").bearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, TestTokens.user("plain").bearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                            TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin-1", "Admin").bearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, TestTokens.user("cfo-1", "CFO").bearer()))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(approvalRequestRepository, policyExceptionRepository);
    }

    @Test
    @DisplayName("authenticated authorized role without tid gets 403 TENANT_REQUIRED without touching repositories")
    void missingTenantReturns403() throws Exception {
        String deskNoTid = TestTokens.user("desk-x", "DealDesk").tenant("").bearer();
        for (String path : List.of(SLA_PATH, COMPLIANCE_PATH)) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, deskNoTid))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verifyNoInteractions(approvalRequestRepository, policyExceptionRepository);
    }

    @Test
    @DisplayName("DRG-501 & DRG-504 return JSON metrics and formula-safe CSV attachment for authorized roles")
    void authorizedReadsJsonAndFormulaSafeCsv() throws Exception {
        ApprovalRequest req = ApprovalRequest.builder()
                .quoteId("Q-500")
                .approvalType(ApprovalType.QUOTE)
                .status(ApprovalStatus.APPROVED)
                .tenantId(TestTokens.TENANT)
                .requesterId("rep-1")
                .approverId("desk-1")
                .approvalTier("DEAL_DESK")
                .breachTypes("DISCOUNT_PERCENT")
                .reason("=HYPERLINK(\"http://bad\",\"click\")")
                .submittedAt(Instant.parse("2026-10-10T08:00:00Z"))
                .approvedAt(Instant.parse("2026-10-10T10:00:00Z"))
                .slaDeadline(Instant.parse("2026-10-10T12:00:00Z"))
                .build();
        req.setId(1L);

        PolicyException ex = PolicyException.builder()
                .tenantId(TestTokens.TENANT)
                .quoteId("Q-500")
                .quoteVersion(1L)
                .policyId(99L)
                .justification("+cmd|' /C calc'!A0")
                .recordedBy("desk-1")
                .expiresAt(Instant.parse("2099-01-01T00:00:00Z"))
                .build();
        ex.setId(2L);
        ex.setCreatedAt(Instant.parse("2026-10-10T09:00:00Z"));

        when(approvalRequestRepository.findByTenantIdAndDeletedFalse(TestTokens.TENANT)).thenReturn(List.of(req));
        when(policyExceptionRepository.findByTenantIdAndDeletedFalse(TestTokens.TENANT)).thenReturn(List.of(ex));

        String bearer = TestTokens.user("desk-1", "DealDesk").bearer();

        mvc.perform(get(SLA_PATH).header(HttpHeaders.AUTHORIZATION, bearer).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalRequests").value(1))
                .andExpect(jsonPath("$.data.decidedCount").value(1))
                .andExpect(jsonPath("$.data.slaMetCount").value(1))
                .andExpect(jsonPath("$.data.averageTurnaroundHours").value(2.0));

        mvc.perform(get(COMPLIANCE_PATH)
                        .param("approverId", "desk-1")
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approverIdFilter").value("desk-1"))
                .andExpect(jsonPath("$.data.totalPolicyExceptions").value(1))
                .andExpect(jsonPath("$.data.totalApprovalRequests").value(1));

        mvc.perform(get(COMPLIANCE_PATH).param("format", "csv").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("text/csv")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"policy-compliance.csv\""))
                .andExpect(content().string(containsString("recordType,recordId,quoteId,policyId")))
                .andExpect(content().string(containsString("'+cmd|' /C calc'!A0")))
                .andExpect(content().string(containsString("\"'=HYPERLINK(\"\"http://bad\"\",\"\"click\"\")\"")));

        mvc.perform(get(COMPLIANCE_PATH).param("format", "xml").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_EXPORT_FORMAT"));
    }
}
