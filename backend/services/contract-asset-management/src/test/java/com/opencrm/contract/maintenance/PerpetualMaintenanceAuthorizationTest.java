package com.opencrm.contract.maintenance;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.ContractLineDto;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityResponse;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalLineAction;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PerpetualMaintenanceAuthorizationTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-556 license-lines API: commercial reads/eligibility, Admin writes, JWT tid required")
class PerpetualMaintenanceAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID LINE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String PATH = "/api/v1/contracts/" + CONTRACT_ID + "/license-lines";

    private static final String REGISTER_BODY = """
            {
              "lineNo": 1,
              "acceptedLineUuid": "acc-line-1",
              "productExternalId": "ONPREM-CORE-PERP",
              "quantity": 64.0000,
              "effectiveFrom": "2026-01-01",
              "chargeType": "ONE_TIME",
              "licenseModel": "PERPETUAL"
            }
            """;

    private static final String ELIGIBILITY_BODY = """
            {
              "contractLineId": "22222222-2222-4222-8222-222222222222",
              "action": "NO_CHANGE"
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            PerpetualMaintenanceSecurityConfiguration.class,
            PerpetualMaintenanceController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean
        PerpetualMaintenanceLinkageService perpetualMaintenanceLinkageService() {
            return Mockito.mock(PerpetualMaintenanceLinkageService.class);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired PerpetualMaintenanceLinkageService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    void anonymousIs401OnAllEndpoints() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(PATH + "/renewal-eligibility").contentType(MediaType.APPLICATION_JSON).content(ELIGIBILITY_BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void missingOrMalformedTidReturns403TenantRequired() throws Exception {
        for (String badTid : new String[]{"", "   ", "not-a-uuid"}) {
            String adminBad = TestTokens.user("admin", "Admin").tenant(badTid).bearer();
            mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, adminBad))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, adminBad)
                            .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(post(PATH + "/renewal-eligibility").header(HttpHeaders.AUTHORIZATION, adminBad)
                            .contentType(MediaType.APPLICATION_JSON).content(ELIGIBILITY_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void commercialRolesCanReadAndEvaluateEligibilityButCannotRegisterLines() throws Exception {
        when(service.listLines(UUID.fromString(TENANT_A), CONTRACT_ID)).thenReturn(List.of());
        when(service.evaluateRenewalEligibility(eq(UUID.fromString(TENANT_A)), eq(CONTRACT_ID), any()))
                .thenReturn(new RenewalEligibilityResponse(
                        CONTRACT_ID, LINE_ID, LicenseModel.PERPETUAL, true,
                        RenewalLineAction.NO_CHANGE, RenewalLineAction.NO_CHANGE, true, null, "ok", null, false, List.of()));

        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A).bearer();
            mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
            mvc.perform(post(PATH + "/renewal-eligibility").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(ELIGIBILITY_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.eligible").value(true));
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                    .andExpect(status().isForbidden());
        }

        // Roleless & Internal.Invoke -> 403 everywhere
        for (String bearer : new String[]{
                TestTokens.user("norole").tenant(TENANT_A).bearer(),
                TestTokens.service("svc", "Internal.Invoke").tenant(TENANT_A).bearer()}) {
            mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
            mvc.perform(post(PATH + "/renewal-eligibility").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(ELIGIBILITY_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void adminCanRegisterLineWithVerifiedTidAndActor() throws Exception {
        UUID tenantUuid = UUID.fromString(TENANT_A);
        when(service.registerLine(eq(tenantUuid), any(), eq(CONTRACT_ID), any()))
                .thenReturn(new ContractLineDto(
                        LINE_ID, tenantUuid, CONTRACT_ID, 1, "acc-line-1", null,
                        "ONPREM-CORE-PERP", null, new BigDecimal("64.0000"), ContractLineStatus.ACTIVE,
                        LocalDate.of(2026, 1, 1), null, ChargeType.ONE_TIME,
                        LicenseModel.PERPETUAL, true, null, Instant.now(), "user:ops-admin"));

        String admin = TestTokens.user("ops-admin", "Admin").tenant(TENANT_A).bearer();
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.licenseModel").value("PERPETUAL"))
                .andExpect(jsonPath("$.data.isPermanent").value(true));

        verify(service).registerLine(
                eq(tenantUuid),
                argThat(actor -> actor != null && !actor.isBlank() && !"system".equalsIgnoreCase(actor)),
                eq(CONTRACT_ID),
                any());
    }
}
