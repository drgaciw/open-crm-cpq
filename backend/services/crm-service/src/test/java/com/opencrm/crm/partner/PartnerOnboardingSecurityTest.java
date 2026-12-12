package com.opencrm.crm.partner;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccessCheckResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountScopeResponse;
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
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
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
@ContextConfiguration(classes = PartnerOnboardingSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-496 /api/v1/organizations/partners RS256 fail-closed RBAC tests")
class PartnerOnboardingSecurityTest {

    private static final String BASE = PartnerOnboardingController.PATH;
    private static final UUID PARTNER_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String ONBOARD_BODY = """
            {
              "organizationId": 100,
              "partnerName": "Northwind Partners",
              "tier": "GOLD",
              "assignedPricebookId": "pb-gold"
            }
            """;
    private static final String SCOPE_BODY = """
            {
              "customerOrganizationId": 200,
              "priceListId": "pl-200"
            }
            """;
    private static final String STATUS_BODY = """
            {"status": "SUSPENDED"}
            """;

    private static final PartnerOnboardingService SERVICE = mock(PartnerOnboardingService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, PartnerOnboardingController.class})
    @ComponentScan(basePackages = "com.opencrm.crm", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        PartnerOnboardingService partnerOnboardingService() {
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
        PartnerAccountScopeResponse scope = new PartnerAccountScopeResponse(
                UUID.randomUUID(), PARTNER_ID, 200L, "pl-200", "admin-1", Instant.now());
        PartnerAccountResponse partner = new PartnerAccountResponse(
                PARTNER_ID, TestTokens.TENANT, 100L, "Northwind Partners", "GOLD", PartnerStatus.ACTIVE,
                "pb-gold", "PARTNER_QUOTER", "admin-1", Instant.now(), List.of(scope));
        when(SERVICE.onboardPartner(any())).thenReturn(partner);
        when(SERVICE.listPartners(any())).thenReturn(List.of(partner));
        when(SERVICE.getPartner(any())).thenReturn(partner);
        when(SERVICE.updateStatus(any(), any())).thenReturn(partner);
        when(SERVICE.assignScope(any(), any())).thenReturn(scope);
        when(SERVICE.listScopedAccounts(any())).thenReturn(List.of(scope));
        when(SERVICE.checkPartnerAccessForCurrentTenant(any(), any(), any()))
                .thenReturn(new PartnerAccessCheckResponse(PARTNER_ID, 200L, "pl-200", true));
    }

    @Test
    @DisplayName("anonymous receives 401 and roleless/service/non-commercial roles receive 403 across all routes")
    void anonymous401AndUnauthorized403() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(ONBOARD_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/" + PARTNER_ID)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/" + PARTNER_ID + "/scopes")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/" + PARTNER_ID + "/scopes").contentType(MediaType.APPLICATION_JSON).content(SCOPE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(BASE + "/" + PARTNER_ID + "/status").contentType(MediaType.APPLICATION_JSON).content(STATUS_BODY))
                .andExpect(status().isUnauthorized());

        List<String> forbidden = List.of(
                TestTokens.user("bob").bearer(),
                TestTokens.service("quote-service", "Internal.Invoke").bearer(),
                TestTokens.user("ops", "SalesOps.AccountMerge").bearer(),
                TestTokens.user("reader", "InstalledBase.Read").bearer());
        for (String bearer : forbidden) {
            mvc.perform(post(BASE).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(ONBOARD_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE + "/" + PARTNER_ID).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + PARTNER_ID + "/scopes").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(SCOPE_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(put(BASE + "/" + PARTNER_ID + "/status").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(STATUS_BODY))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("CPQ.User can read partner views & access checks, but writes stay strictly Admin-only (unshadowed by /organizations/**)")
    void commercialCanReadButOnlyAdminCanWrite() throws Exception {
        String seller = TestTokens.user("partner-user", "CPQ.User").bearer();
        mvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + PARTNER_ID).header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + PARTNER_ID + "/scopes").header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + PARTNER_ID + "/access-check")
                        .param("customerOrganizationId", "200")
                        .header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());

        for (String nonAdmin : List.of("CPQ.User", "DealDesk", "SalesVP", "CFO")) {
            String bearer = TestTokens.user("u-" + nonAdmin, nonAdmin).bearer();
            mvc.perform(post(BASE).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(ONBOARD_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + PARTNER_ID + "/scopes").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(SCOPE_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(put(BASE + "/" + PARTNER_ID + "/status").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(STATUS_BODY))
                    .andExpect(status().isForbidden());
        }

        String admin = TestTokens.user("alice", "Admin").bearer();
        mvc.perform(post(BASE).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(ONBOARD_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(PARTNER_ID.toString()));
        mvc.perform(post(BASE + "/" + PARTNER_ID + "/scopes").header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(SCOPE_BODY))
                .andExpect(status().isCreated());
        mvc.perform(put(BASE + "/" + PARTNER_ID + "/status").header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(STATUS_BODY))
                .andExpect(status().isOk());

        // Unmapped DELETE is fail-closed even for Admin
        mvc.perform(delete(BASE + "/" + PARTNER_ID).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
    }
}
