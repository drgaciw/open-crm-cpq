package com.opencrm.approval.controller;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.service.ApprovalRefVerificationService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1007 RS256 MockMvc RBAC & wire-contract tests for {@code GET /api/v1/approvals/internal/verify}.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = InternalApprovalVerificationSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-1007 GET /api/v1/approvals/internal/verify security & wire contract tests")
class InternalApprovalVerificationSecurityTest {

    private static final String PATH = "/api/v1/approvals/internal/verify";

    private static final ApprovalRefVerificationService SERVICE = mock(ApprovalRefVerificationService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, InternalApprovalVerificationController.class})
    @ComponentScan(basePackages = "com.opencrm.approval", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        ApprovalRefVerificationService approvalRefVerificationService() {
            return SERVICE;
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
        reset(SERVICE);
    }

    @Test
    @DisplayName("anonymous receives 401; non-Internal.Invoke and user tokens receive 403 without reaching service")
    void anonymous401AndNonInternalInvoke403() throws Exception {
        mvc.perform(get(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT))
                .andExpect(status().isUnauthorized());

        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin", "Internal.Invoke"}) {
            mvc.perform(get(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", role).bearer()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob").bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("pricing-service").bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());

        verify(SERVICE, never()).verify(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Internal.Invoke service caller receives pinned JSON envelope for all 5 verification outcomes")
    void internalInvokeServiceReceivesPinnedWireContract() throws Exception {
        String pricingService = TestTokens.service("pricing-service", "Internal.Invoke").bearer();

        when(SERVICE.verify("APR-42", TestTokens.TENANT, null, null)).thenReturn(new ApprovalRefVerificationDto(
                true, ApprovalRefVerificationStatus.VALID_APPROVED, 42L, ApprovalStatus.APPROVED, TestTokens.TENANT));
        mvc.perform(get(PATH).param("ref", "APR-42").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, pricingService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.status").value("VALID_APPROVED"))
                .andExpect(jsonPath("$.data.approvalId").value(42))
                .andExpect(jsonPath("$.data.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.data.tenantId").value(TestTokens.TENANT));

        when(SERVICE.verify("APR-999", TestTokens.TENANT, null, null)).thenReturn(ApprovalRefVerificationDto.notFound());
        mvc.perform(get(PATH).param("ref", "APR-999").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, pricingService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("NOT_FOUND"))
                .andExpect(jsonPath("$.data.approvalId").doesNotExist())
                .andExpect(jsonPath("$.data.approvalStatus").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist());

        when(SERVICE.verify("APR-77", TestTokens.TENANT, null, null)).thenReturn(ApprovalRefVerificationDto.tenantMismatch());
        mvc.perform(get(PATH).param("ref", "APR-77").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, pricingService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("TENANT_MISMATCH"))
                .andExpect(jsonPath("$.data.approvalId").doesNotExist())
                .andExpect(jsonPath("$.data.approvalStatus").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist());

        when(SERVICE.verify("APR-55", TestTokens.TENANT, null, null)).thenReturn(new ApprovalRefVerificationDto(
                false, ApprovalRefVerificationStatus.NOT_APPROVED, 55L, ApprovalStatus.PENDING, TestTokens.TENANT));
        mvc.perform(get(PATH).param("ref", "APR-55").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, pricingService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("NOT_APPROVED"))
                .andExpect(jsonPath("$.data.approvalId").value(55))
                .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"));

        when(SERVICE.verify("APR-81", TestTokens.TENANT, null, null)).thenReturn(new ApprovalRefVerificationDto(
                false, ApprovalRefVerificationStatus.SUPERSEDED, 81L, ApprovalStatus.SUPERSEDED, TestTokens.TENANT));
        mvc.perform(get(PATH).param("ref", "APR-81").param("tenantId", TestTokens.TENANT)
                        .header(HttpHeaders.AUTHORIZATION, pricingService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("SUPERSEDED"))
                .andExpect(jsonPath("$.data.approvalId").value(81))
                .andExpect(jsonPath("$.data.approvalStatus").value("SUPERSEDED"));
    }

    @Test
    @DisplayName("forwards type and repeated quoteId params and pins WRONG_TYPE / QUOTE_MISMATCH on the wire")
    void forwardsScopeParamsAndPinsScopeOutcomes() throws Exception {
        String camService = TestTokens.service("contract-asset-management", "Internal.Invoke").bearer();

        when(SERVICE.verify("APR-61", TestTokens.TENANT, "CONTRACT_MODIFICATION", java.util.List.of("Q-1", "11")))
                .thenReturn(new ApprovalRefVerificationDto(
                        false, ApprovalRefVerificationStatus.WRONG_TYPE, 61L, ApprovalStatus.APPROVED, TestTokens.TENANT));
        mvc.perform(get(PATH).param("ref", "APR-61").param("tenantId", TestTokens.TENANT)
                        .param("type", "CONTRACT_MODIFICATION").param("quoteId", "Q-1").param("quoteId", "11")
                        .header(HttpHeaders.AUTHORIZATION, camService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("WRONG_TYPE"))
                .andExpect(jsonPath("$.data.approvalId").value(61));

        when(SERVICE.verify("APR-62", TestTokens.TENANT, "CONTRACT_MODIFICATION", java.util.List.of("Q-2")))
                .thenReturn(new ApprovalRefVerificationDto(
                        false, ApprovalRefVerificationStatus.QUOTE_MISMATCH, 62L, ApprovalStatus.APPROVED, TestTokens.TENANT));
        mvc.perform(get(PATH).param("ref", "APR-62").param("tenantId", TestTokens.TENANT)
                        .param("type", "CONTRACT_MODIFICATION").param("quoteId", "Q-2")
                        .header(HttpHeaders.AUTHORIZATION, camService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.status").value("QUOTE_MISMATCH"))
                .andExpect(jsonPath("$.data.approvalId").value(62));
    }
}
