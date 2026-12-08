package com.opencrm.contract.documents.apply;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.controller.AmendmentAdminApplyController;
import com.opencrm.contract.controller.DocumentApplyController;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.security.DocumentApplyAdminSecurityConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-628 role-gated Admin/Ops apply authorization tests: Admin role required, verified JWT tid
 * fail-closed (403 TENANT_REQUIRED), cross-tenant 404, correlation id resolution, and preservation
 * of /internal/v1/amendments/{id}:apply Internal.Invoke boundary.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentAdminApplyAuthorizationTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class AmendmentAdminApplyAuthorizationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentAdminApplyController.class,
            DocumentApplyController.class,
            DocumentApplyAdminSecurityConfiguration.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean
        DocumentApplyOrchestrator documentApplyOrchestrator() {
            return Mockito.mock(DocumentApplyOrchestrator.class);
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DocumentApplyOrchestrator orchestrator;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(orchestrator);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter(), context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                        .startsWith("Bearer"));
        verifyNoInteractions(orchestrator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Legal", "InstalledBase.Read", "Internal.Invoke", ""})
    void nonAdminRolesAreForbiddenOnAdminApplyRoute(String role) throws Exception {
        String[] roles = role.isEmpty() ? new String[0] : new String[] {role};
        mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-user", roles).bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(orchestrator);
    }

    @Test
    void adminWithBlankOrMalformedTidFailsClosedWith403TenantRequired() throws Exception {
        for (String tid : new String[] {"", "not-a-uuid"}) {
            mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.user("ops-admin", "Admin").tenant(tid).bearer()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verifyNoInteractions(orchestrator);
    }

    @Test
    void adminJwtWithoutTidClaimFailsClosedWith403TenantRequired() throws Exception {
        MockMvc withContext = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
        withContext.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                        .with(jwt().jwt(token -> token.subject("ops-admin"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        verifyNoInteractions(orchestrator);
    }

    @Test
    void adminWithVerifiedTidReachesOrchestratorWithResolvedCorrelationAndIgnoresSpoofedTenantHeader() throws Exception {
        UUID amendmentId = UUID.randomUUID();
        when(orchestrator.apply(any())).thenReturn(new ApplyResult(AmendmentDocumentStatus.APPLIED, false));

        String echoedCorr = mvc.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-admin", "Admin").bearer())
                        .header("X-Tenant-Id", "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
                        .header(CorrelationIdFilter.HEADER, "corr-admin-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pins\":[{\"unitNo\":1,\"pricebookVersion\":\"pb-1\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(amendmentId.toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);

        assertThat(echoedCorr).isEqualTo("corr-admin-1");
        verify(orchestrator).apply(argThat(cmd ->
                cmd.amendmentId().equals(amendmentId)
                        && cmd.tenantId().equals(UUID.fromString(TestTokens.TENANT))
                        && cmd.authorities().contains("ROLE_ADMIN")
                        && "corr-admin-1".equals(cmd.correlationId())
                        && "pb-1".equals(cmd.observedPricebookByUnit().get(1))
                        && cmd.enforceCreatorSeparation()));
    }

    @Test
    void crossTenantDocumentReturns404NotFound() throws Exception {
        UUID amendmentId = UUID.randomUUID();
        when(orchestrator.apply(any())).thenThrow(new ResourceNotFoundException("Amendment", amendmentId.toString()));

        mvc.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-admin", "Admin").bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void malformedPinsAreRejectedBeforeOrchestrator() throws Exception {
        mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-admin", "Admin").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pins\":[{\"unitNo\":0,\"pricebookVersion\":\"pb-1\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_REJECTED"));
        verifyNoInteractions(orchestrator);
    }

    @Test
    void internalApplyEndpointRemainsStrictlyInternalInvokeAndForbidsAdmin() throws Exception {
        UUID amendmentId = UUID.randomUUID();
        mvc.perform(post(DocumentApplyController.PATH, amendmentId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-admin", "Admin").bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(orchestrator);

        when(orchestrator.apply(any())).thenReturn(new ApplyResult(AmendmentDocumentStatus.APPLIED, false));
        mvc.perform(post(DocumentApplyController.PATH, amendmentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                .andExpect(status().isOk());
        verify(orchestrator).apply(argThat(cmd ->
                cmd.amendmentId().equals(amendmentId)
                        && !cmd.enforceCreatorSeparation()));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentAdminApplyController.class,
            DocumentApplyController.class,
            DocumentApplyAdminSecurityConfiguration.class,
            GlobalExceptionHandler.class
    })
    static class AuditEnabledApp {
        @Bean
        DocumentApplyOrchestrator documentApplyOrchestrator() {
            return Mockito.mock(DocumentApplyOrchestrator.class);
        }

        @Bean
        AuditTrailService auditTrailService() {
            return Mockito.mock(AuditTrailService.class);
        }
    }

    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @ExtendWith(SpringExtension.class)
    @WebAppConfiguration
    @ContextConfiguration(classes = AuditEnabledApp.class)
    @TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
    class WithAuditTrail {

        @Autowired
        private WebApplicationContext auditContext;

        @Autowired
        private DocumentApplyOrchestrator auditOrchestrator;

        @Autowired
        private AuditTrailService auditTrailService;

        private MockMvc auditMvc;

        @BeforeEach
        void setUpAuditMvc() {
            Mockito.reset(auditOrchestrator, auditTrailService);
            auditMvc = MockMvcBuilders.webAppContextSetup(auditContext)
                    .addFilters(new CorrelationIdFilter(), auditContext.getBean("springSecurityFilterChain", Filter.class))
                    .build();
        }

        @Test
        void tenantRequiredAppendsOneBc20AuditEntryWhenAuditTrailServicePresent() throws Exception {
            UUID amendmentId = UUID.randomUUID();
            auditMvc.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.user("ops-admin", "Admin").tenant("not-a-uuid").bearer())
                            .header(CorrelationIdFilter.HEADER, "corr-missing-tid"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

            verifyNoInteractions(auditOrchestrator);
            ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
            verify(auditTrailService).append(captor.capture());
            AppendAuditEntryCommand entry = captor.getValue();
            assertThat(entry.tenantId()).isNull();
            assertThat(entry.aggregateType()).isEqualTo("AmendmentDocument");
            assertThat(entry.aggregateId()).isEqualTo(amendmentId.toString());
            assertThat(entry.principal()).isEqualTo("ops-admin");
            assertThat(entry.action()).isEqualTo(DocumentApplyOrchestrator.EVENT_REFUSED);
            assertThat(entry.details())
                    .contains("reason=TENANT_REQUIRED")
                    .contains("authorities=")
                    .contains("ROLE_ADMIN")
                    .contains("correlationId=corr-missing-tid");
            assertThat(entry.occurredAt()).isNotNull();
            assertThat(entry.occurredAt().getNano() % 1_000).isZero();
        }

        @Test
        void jwtWithoutTidClaimAppendsOneBc20AuditEntry() throws Exception {
            UUID amendmentId = UUID.randomUUID();
            MockMvc withContext = MockMvcBuilders.webAppContextSetup(auditContext)
                    .addFilters(new CorrelationIdFilter())
                    .apply(springSecurity())
                    .build();
            withContext.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                            .header(CorrelationIdFilter.HEADER, "corr-no-tid-claim")
                            .with(jwt().jwt(token -> token.subject("ops-admin"))
                                    .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

            verifyNoInteractions(auditOrchestrator);
            ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
            verify(auditTrailService).append(captor.capture());
            AppendAuditEntryCommand entry = captor.getValue();
            assertThat(entry.tenantId()).isNull();
            assertThat(entry.aggregateId()).isEqualTo(amendmentId.toString());
            assertThat(entry.action()).isEqualTo(DocumentApplyOrchestrator.EVENT_REFUSED);
            assertThat(entry.details())
                    .contains("reason=TENANT_REQUIRED")
                    .contains("correlationId=corr-no-tid-claim");
        }
    }
}
