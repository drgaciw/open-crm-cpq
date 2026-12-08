package com.opencrm.contract.renewalsettings;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityResponse;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityStatus;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsDto;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-596 {@link RenewalAutomationSettingsController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RenewalAutomationSettingsAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class RenewalAutomationSettingsAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final RenewalAutomationSettingsService SERVICE = mock(RenewalAutomationSettingsService.class);

    private static final String PUT_BODY = """
            {"autoRenewEnabled":false,"autoKickoffEnabled":true,"autoKickoffLeadDays":60,"noticePeriodDays":30,"reason":"Opt-in"}
            """;
    private static final String ELIG_BODY = """
            {"renewalDate":"2026-12-31","asOfDate":"2026-11-15","hasOpenRenewalDraft":false}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            RenewalAutomationSettingsSecurityConfiguration.class,
            RenewalAutomationSettingsController.class
    })
    static class App {
        @Bean
        RenewalAutomationSettingsService renewalAutomationSettingsService() {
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
        when(SERVICE.getOrDefault(any(), any())).thenReturn(
                new RenewalSettingsDto(CONTRACT_ID, false, false, 90, null, 30, false, null));
        when(SERVICE.listAuditTrail(any(), any())).thenReturn(List.of());
        when(SERVICE.upsertSettings(any(), any(), any(), any())).thenReturn(
                new RenewalSettingsDto(CONTRACT_ID, false, true, 60, 30, 30, true, null));
        when(SERVICE.evaluateKickoffEligibility(any(), any(), any())).thenReturn(
                new KickoffEligibilityResponse(
                        CONTRACT_ID, true, KickoffEligibilityStatus.ELIGIBLE_FOR_DRAFT,
                        LocalDate.of(2026, 12, 31), LocalDate.of(2026, 11, 15),
                        LocalDate.of(2026, 10, 2), 90, 30));
    }

    @Test
    void anonymousIs401AndNonAdminPutIs403() throws Exception {
        String path = "/api/v1/contracts/" + CONTRACT_ID + "/renewal-settings";

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(PUT_BODY))
                .andExpect(status().isUnauthorized());

        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String roleless = TestTokens.user("nobody").tenant(TENANT_A.toString()).bearer();

        mvc.perform(put(path)
                        .header(HttpHeaders.AUTHORIZATION, cpq)
                        .contentType(MediaType.APPLICATION_JSON).content(PUT_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, roleless))
                .andExpect(status().isForbidden());
        verifyNoInteractions(SERVICE);
    }

    @Test
    void commercialCanReadAuditAndEvaluateAndAdminCanUpsert() throws Exception {
        String path = "/api/v1/contracts/" + CONTRACT_ID + "/renewal-settings";
        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String admin = TestTokens.user("ada", "Admin").tenant(TENANT_A.toString()).bearer();

        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, cpq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoKickoffEnabled").value(false));
        mvc.perform(get(path + "/audit").header(HttpHeaders.AUTHORIZATION, cpq))
                .andExpect(status().isOk());
        mvc.perform(post(path + "/kickoff-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, cpq)
                        .contentType(MediaType.APPLICATION_JSON).content(ELIG_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ELIGIBLE_FOR_DRAFT"));

        mvc.perform(put(path)
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(PUT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoKickoffEnabled").value(true));
    }
}
