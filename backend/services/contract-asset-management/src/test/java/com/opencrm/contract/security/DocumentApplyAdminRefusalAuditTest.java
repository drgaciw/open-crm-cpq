package com.opencrm.contract.security;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.controller.AmendmentAdminApplyController;
import com.opencrm.contract.controller.DocumentApplyController;
import com.opencrm.contract.documents.apply.ApplyResult;
import com.opencrm.contract.documents.apply.DocumentApplyOrchestrator;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.EntraRoleAuthorities;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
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

import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-582 / DRG-628 chain-level 403 refusal audit tests for {@link DocumentApplyAdminRefusalAuditListener}
 * running under the real {@link OpenCrmSecurityAutoConfiguration} filter chain.
 */
@Tag("unit")
class DocumentApplyAdminRefusalAuditTest {

    @Nested
    @ExtendWith(SpringExtension.class)
    @WebAppConfiguration
    @ContextConfiguration(classes = AuditedChainApp.class)
    @TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
    class WithAuditTrailService {

        @Autowired
        private WebApplicationContext context;

        @Autowired
        private DocumentApplyOrchestrator orchestrator;

        @Autowired
        private AuditTrailService auditTrailService;

        private MockMvc mvc;

        @BeforeEach
        void setUp() {
            Mockito.reset(orchestrator, auditTrailService);
            mvc = MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(new CorrelationIdFilter(), context.getBean("springSecurityFilterChain", Filter.class))
                    .build();
        }

        @ParameterizedTest
        @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Legal", "Internal.Invoke", ""})
        void authenticatedNonAdminRoleIsForbiddenAndWritesExactlyOneRefusalAudit(String role) throws Exception {
            UUID amendmentId = UUID.randomUUID();
            String[] roles = role.isEmpty() ? new String[0] : new String[] {role};

            mvc.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-user", roles).bearer())
                            .header(CorrelationIdFilter.HEADER, "corr-refusal-403"))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(orchestrator);

            ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
            verify(auditTrailService, times(1)).append(captor.capture());

            AppendAuditEntryCommand entry = captor.getValue();
            assertThat(entry.tenantId()).isEqualTo(TestTokens.TENANT);
            assertThat(entry.aggregateType()).isEqualTo("AmendmentDocument");
            assertThat(entry.aggregateId()).isEqualTo(amendmentId.toString());
            assertThat(entry.principal()).isEqualTo("ops-user");
            assertThat(entry.action()).isEqualTo("APPLY_REFUSED");
            assertThat(entry.details())
                    .contains("reason=ROLE_FORBIDDEN")
                    .contains("authorities=")
                    .contains("correlationId=corr-refusal-403")
                    .contains("path=/api/v1/contracts/amendments/" + amendmentId + ":apply")
                    .doesNotContain("ROLE_ADMIN");
            String authoritiesPart = entry.details().substring(
                    entry.details().indexOf("authorities=") + "authorities=".length(),
                    entry.details().indexOf(";correlationId="));
            if (role.isEmpty()) {
                assertThat(authoritiesPart).doesNotContain("ROLE_");
            } else {
                assertThat(authoritiesPart).contains(EntraRoleAuthorities.authorityFor(role));
            }
            assertThat(entry.occurredAt()).isNotNull();
            assertThat(entry.occurredAt()).isEqualTo(entry.occurredAt().truncatedTo(ChronoUnit.MICROS));
        }

        @Test
        void anonymousCallerReceives401AndWritesZeroRefusalAudits() throws Exception {
            mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                            .header(CorrelationIdFilter.HEADER, "corr-anon-401"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(result -> assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                            .startsWith("Bearer"));

            verifyNoInteractions(orchestrator);
            verifyNoInteractions(auditTrailService);
        }

        @Test
        void adminCallerReceives200AndWritesZeroChainRefusalAudits() throws Exception {
            UUID amendmentId = UUID.randomUUID();
            when(orchestrator.apply(any())).thenReturn(new ApplyResult(AmendmentDocumentStatus.APPLIED, false));

            mvc.perform(post(AmendmentAdminApplyController.PATH, amendmentId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-admin", "Admin").bearer())
                            .header(CorrelationIdFilter.HEADER, "corr-admin-200"))
                    .andExpect(status().isOk());

            verify(orchestrator, times(1)).apply(any());
            verifyNoInteractions(auditTrailService);
        }

        @Test
        void nonMatchingRoutesAndMethodsDoNotTriggerAdminApplyRefusalAudit() throws Exception {
            UUID amendmentId = UUID.randomUUID();

            // Internal route 403 is outside /api/v1/contracts/amendments/{id}:apply
            mvc.perform(post(DocumentApplyController.PATH, amendmentId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-user", "CPQ.User").bearer()))
                    .andExpect(status().isForbidden());

            // Non-POST method on the admin apply path is not matched by the POST-only listener
            mvc.perform(get(AmendmentAdminApplyController.PATH, amendmentId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-user", "CPQ.User").bearer()))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(orchestrator);
            verifyNoInteractions(auditTrailService);
        }

        @Test
        void longAmendmentSegmentIsCappedTo100CharsAndMalformedTidFallsBackToNullTenant() throws Exception {
            String overlongId = "a".repeat(140);

            mvc.perform(post("/api/v1/contracts/amendments/{amendmentId}:apply", overlongId)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.user("ops-user", "DealDesk").tenant("not-a-uuid").bearer())
                            .header(CorrelationIdFilter.HEADER, "corr-cap-100"))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(orchestrator);

            ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
            verify(auditTrailService, times(1)).append(captor.capture());

            AppendAuditEntryCommand entry = captor.getValue();
            assertThat(entry.tenantId()).isNull();
            assertThat(entry.aggregateId()).hasSize(100).isEqualTo("a".repeat(100));
            assertThat(entry.action()).isEqualTo("APPLY_REFUSED");
            assertThat(entry.details()).contains("reason=ROLE_FORBIDDEN").contains("correlationId=corr-cap-100");
        }
    }

    @Nested
    @ExtendWith(SpringExtension.class)
    @WebAppConfiguration
    @ContextConfiguration(classes = DataSourceLessChainApp.class)
    @TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
    class WithoutAuditTrailService {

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
        void contextWithoutAuditTrailServiceBootsCleanlyAndReturns403WithoutNpe() throws Exception {
            assertThat(context.getBeanProvider(AuditTrailService.class).getIfAvailable()).isNull();

            mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID())
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("ops-user", "CPQ.User").bearer()))
                    .andExpect(status().isForbidden());

            mvc.perform(post(AmendmentAdminApplyController.PATH, UUID.randomUUID()))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(orchestrator);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentAdminApplyController.class,
            DocumentApplyController.class,
            DocumentApplyAdminSecurityConfiguration.class,
            DocumentApplyAdminRefusalAuditListener.class,
            GlobalExceptionHandler.class
    })
    static class AuditedChainApp {
        @Bean
        DocumentApplyOrchestrator documentApplyOrchestrator() {
            return Mockito.mock(DocumentApplyOrchestrator.class);
        }

        @Bean
        AuditTrailService auditTrailService() {
            return Mockito.mock(AuditTrailService.class);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentAdminApplyController.class,
            DocumentApplyAdminSecurityConfiguration.class,
            DocumentApplyAdminRefusalAuditListener.class,
            GlobalExceptionHandler.class
    })
    static class DataSourceLessChainApp {
        @Bean
        DocumentApplyOrchestrator documentApplyOrchestrator() {
            return Mockito.mock(DocumentApplyOrchestrator.class);
        }
    }
}
