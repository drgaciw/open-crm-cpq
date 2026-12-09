package com.opencrm.crm.reforecast;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.security.CurrentActor;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentReforecastAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-600 /api/v1/deals/reforecast RS256 RBAC, tid, and default-off 503 tests")
class AmendmentReforecastAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String PREVIEW_PATH = AmendmentReforecastController.PATH + "/preview";
    private static final String TRIGGER_PATH = AmendmentReforecastController.PATH + "/trigger";
    private static final String BODY = """
            {
              "dealId": "DEAL-600",
              "documentId": "11111111-1111-4111-8111-111111111111",
              "revisionNo": 2,
              "priorRevisionNo": 1,
              "contentDigest": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "camArr": 12000.00,
              "termMonths": 18,
              "amendmentCurrency": "USD",
              "dealCurrency": "USD",
              "impactedLineCount": 2
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentReforecastSecurityConfiguration.class,
            AmendmentReforecastController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean
        AmendmentReforecastService amendmentReforecastService() {
            return new AmendmentReforecastService(false);
        }

        @Bean
        CurrentActor currentActor() {
            return new CurrentActor("service:crm-service", false);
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
    }

    @Test
    @DisplayName("anonymous 401; roleless, Internal.Invoke, InstalledBase.Read, SalesOps.AccountMerge 403; missing tid 403 TENANT_REQUIRED; commercial roles 200 preview / 503 trigger")
    void rbacTidAndDefaultOffMatrix() throws Exception {
        // Anonymous -> 401
        mvc.perform(post(PREVIEW_PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(TRIGGER_PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());

        // Roleless -> 403
        String noRole = TestTokens.user("bob").tenant(TENANT_A).bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(TRIGGER_PATH).header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        // Internal.Invoke -> 403
        String internalSvc = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, internalSvc)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        // SalesOps.AccountMerge -> 403
        String salesOps = TestTokens.user("ops", "SalesOps.AccountMerge").tenant(TENANT_A).bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, salesOps)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        // InstalledBase.Read -> 403
        String installedBase = TestTokens.user("ib", "InstalledBase.Read").tenant(TENANT_A).bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, installedBase)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        // Missing tid -> 403 TENANT_REQUIRED
        String missingTid = TestTokens.user("alice", "CPQ.User").tenant("").bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, missingTid)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(AmendmentReforecastService.TENANT_REQUIRED));
        mvc.perform(post(TRIGGER_PATH).header(HttpHeaders.AUTHORIZATION, missingTid)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(AmendmentReforecastService.TENANT_REQUIRED));

        // Commercial roles -> 200 preview & 503 REFORECAST_DISABLED trigger
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A).bearer();
            mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.dryRun").value(true))
                    .andExpect(jsonPath("$.data.liveReforecastEnabled").value(false))
                    .andExpect(jsonPath("$.data.dealMutated").value(false))
                    .andExpect(jsonPath("$.data.amendmentEventsReserved").value(true))
                    .andExpect(jsonPath("$.data.summary.tcvDelta").value(18000.00));

            mvc.perform(post(TRIGGER_PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value(AmendmentReforecastService.REFORECAST_DISABLED));
        }
    }
}
