package com.opencrm.crm.deal.registration;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.DealRegistrationResponse;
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

import java.math.BigDecimal;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = DealRegistrationSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-498 /api/v1/deal-registrations RS256 fail-closed RBAC tests")
class DealRegistrationSecurityTest {

    private static final String BASE = DealRegistrationController.PATH;
    private static final UUID REG_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String REGISTER_BODY = """
            {
              "accountId": 42,
              "partnerId": "partner-007",
              "dealName": "Acme Expansion",
              "estimatedAmount": 120000.00,
              "currencyCode": "USD"
            }
            """;
    private static final String APPROVE_BODY = """
            {"notes": "Approved after conflict check"}
            """;
    private static final String REJECT_BODY = """
            {"notes": "Direct rep already engaged"}
            """;

    private static final DealRegistrationService SERVICE = mock(DealRegistrationService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, DealRegistrationController.class})
    @ComponentScan(basePackages = "com.opencrm.crm", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        DealRegistrationService dealRegistrationService() {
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
        DealRegistrationResponse sample = new DealRegistrationResponse(
                REG_ID, TestTokens.TENANT, 42L, "partner-007", "Acme Expansion",
                new BigDecimal("120000.00"), "USD", DealRegistrationStatus.SUBMITTED, false, List.of(),
                "oid-partner", null, null, Instant.now(), null);
        when(SERVICE.registerDeal(any())).thenReturn(sample);
        when(SERVICE.listRegistrations(any(), any())).thenReturn(List.of(sample));
        when(SERVICE.getRegistration(any())).thenReturn(sample);
        when(SERVICE.approveRegistration(any(), any())).thenReturn(sample);
        when(SERVICE.rejectRegistration(any(), any())).thenReturn(sample);
    }

    @Test
    @DisplayName("anonymous receives 401 and roleless/service/non-commercial roles receive 403 across all routes")
    void anonymous401AndUnauthorized403() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/" + REG_ID)).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/" + REG_ID + "/approve").contentType(MediaType.APPLICATION_JSON).content(APPROVE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/" + REG_ID + "/reject").contentType(MediaType.APPLICATION_JSON).content(REJECT_BODY))
                .andExpect(status().isUnauthorized());

        List<String> forbiddenBearers = List.of(
                TestTokens.user("bob").bearer(),
                TestTokens.service("quote-service", "Internal.Invoke").bearer(),
                TestTokens.user("ops", "SalesOps.AccountMerge").bearer(),
                TestTokens.user("reader", "InstalledBase.Read").bearer());
        for (String bearer : forbiddenBearers) {
            mvc.perform(post(BASE).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE + "/" + REG_ID).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + REG_ID + "/approve").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(APPROVE_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + REG_ID + "/reject").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(REJECT_BODY))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("CPQ.User can submit and read registrations but receives 403 on approve and reject")
    void cpqUserCanSubmitAndReadButCannotApproveOrReject() throws Exception {
        String seller = TestTokens.user("partner-rep", "CPQ.User").bearer();

        mvc.perform(post(BASE).header(HttpHeaders.AUTHORIZATION, seller)
                        .contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(REG_ID.toString()));
        mvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + REG_ID).header(HttpHeaders.AUTHORIZATION, seller))
                .andExpect(status().isOk());

        mvc.perform(post(BASE + "/" + REG_ID + "/approve").header(HttpHeaders.AUTHORIZATION, seller)
                        .contentType(MediaType.APPLICATION_JSON).content(APPROVE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/" + REG_ID + "/reject").header(HttpHeaders.AUTHORIZATION, seller)
                        .contentType(MediaType.APPLICATION_JSON).content(REJECT_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("DealDesk, SalesVP, CFO, and Admin can approve/reject; DELETE is denied even for Admin")
    void approversPassAndDeleteDenied() throws Exception {
        for (String role : List.of("DealDesk", "SalesVP", "CFO", "Admin")) {
            String bearer = TestTokens.user("mgr-" + role, role).bearer();
            mvc.perform(post(BASE + "/" + REG_ID + "/approve").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(APPROVE_BODY))
                    .andExpect(status().isOk());
            mvc.perform(post(BASE + "/" + REG_ID + "/reject").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(REJECT_BODY))
                    .andExpect(status().isOk());
        }

        mvc.perform(delete(BASE + "/" + REG_ID).header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").bearer()))
                .andExpect(status().isForbidden());
    }
}
