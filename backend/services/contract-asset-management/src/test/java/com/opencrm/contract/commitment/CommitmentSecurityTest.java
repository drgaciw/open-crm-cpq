package com.opencrm.contract.commitment;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static com.opencrm.contract.commitment.MinimumSpendServiceTest.RECORDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CommitmentSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class CommitmentSecurityTest {
    @MockitoBean CommitmentLedger ledger;
    @MockitoSpyBean CommitmentProperties properties;
    @MockitoBean AuditTrailService trail;
    @MockitoBean PlatformTransactionManager transactions;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CommitmentSecurityConfiguration.class,
            CommitmentController.class, MinimumSpendService.class, CommitmentCloseAuditor.class, GlobalExceptionHandler.class})
    static class App {}

    @Test
    void closeRejectsClientTermsGrantsAndTierAmountsEvenWithValidIdentifiers(
            @Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String bearer = TestTokens.user("u", "Admin").tenant("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa").bearer();
        for (String extra : new String[]{"\"agreement\":{}", "\"minimum\":0", "\"eligibleSkus\":[\"ANY\"]",
                "\"carry\":\"EXPIRE\"", "\"newCredits\":[]", "\"charges\":[]", "\"tiers\":[99999]"}) {
            mvc.perform(post(CommitmentController.PATH + "/close").header("Authorization", bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("""
                            {"agreementId":"A","agreementVersion":4,"periodStart":"2026-01-01",
                             "revision":1,"supersedes":null,"billedEvidenceRef":"invoice-1",%s}
                            """.formatted(extra))).andExpect(status().isBadRequest());
        }
        verify(trail, times(7)).append(argThat(entry -> entry.details().contains("MALFORMED")));
    }

    @Test
    void malformedJsonUsesVerifiedCallerAndNeverRecordsTheBody(@Autowired WebApplicationContext context)
            throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String tenant = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
        String token = TestTokens.user("admin", "Admin").tenant(tenant).bearer();
        mvc.perform(post(CommitmentController.PATH + "/close").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"charges\": [\"private-commercial-data\""))
                .andExpect(status().isBadRequest());
        verify(trail).append(argThat(entry -> tenant.equals(entry.tenantId())
                && TestTokens.oidOf("admin").equals(entry.principal())
                && entry.details().contains("MALFORMED") && !entry.details().contains("private-commercial-data")
                && !entry.details().contains(token)));
    }

    @Test
    void t28_requiresRoleAndTokenTenantAndDefaultsOff(@Autowired WebApplicationContext context) throws Exception {
        assertThat(context.getBean(CommitmentProperties.class).enabled()).isFalse();
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String path = "/api/v1/contracts/commitments/close";
        String tenant = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
        String allowed = "Admin";
        String body = JsonMapper.builder().build().writeValueAsString(MinimumSpendServiceTest.input("invoice-1", 1, null));
        for (String denied : new String[]{TestTokens.user("u", "CPQ.User").tenant(tenant).bearer(),
                TestTokens.user("u", allowed).tenant(" ").bearer()}) {
            mvc.perform(post(path).header("Authorization", denied).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isForbidden());
        }
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).header("Authorization", TestTokens.user("u", "CPQ.User").tenant(tenant).bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isForbidden());
        mvc.perform(post(path).header("Authorization", TestTokens.user("u", allowed).tenant(" ").bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isBadRequest());
        verifyNoInteractions(trail);

        String token = TestTokens.user("u", allowed).tenant(tenant).bearer();
        mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        verify(trail).append(argThat(entry -> entry.details().contains("MINIMUM_SPEND_DISABLED")));
        verifyNoInteractions(ledger);

        doReturn(true).when(properties).enabled();
        when(ledger.recorded(any(), any(), anyInt(), any())).thenReturn(Optional.of(RECORDED));
        mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        var row = org.mockito.ArgumentCaptor.forClass(Settlement.class);
        verify(ledger).append(row.capture());
        when(ledger.find(any(), any(), any(), anyInt())).thenReturn(Optional.of(row.getValue()));
        String evidence = "/api/v1/contracts/commitments/settlements/A/2026-01-01/1";
        mvc.perform(get(evidence).header("Authorization", TestTokens.user("u", "CPQ.User").tenant(tenant).bearer()))
                .andExpect(status().isForbidden());
        for (String role : new String[]{"CFO", "Admin"}) {
            mvc.perform(get(evidence).header("Authorization", TestTokens.user("u", role).tenant(tenant).bearer()))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void failedAuditCannotExposeAnInternalErrorAsAConflict(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        doReturn(true).when(properties).enabled();
        when(ledger.recorded(any(), any(), anyInt(), any())).thenReturn(Optional.of(RECORDED));
        when(trail.append(any())).thenThrow(new IllegalStateException("private-failure"));
        var result = mvc.perform(post(CommitmentController.PATH + "/close")
                        .header("Authorization", TestTokens.user("u", "Admin")
                                .tenant("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"agreementId":"A","agreementVersion":4,"periodStart":"2026-01-01"}
                                """))
                .andExpect(status().isInternalServerError()).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("private-failure");
    }
}
