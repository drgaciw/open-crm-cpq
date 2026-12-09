package com.opencrm.pricing.amendment;

import com.opencrm.pricing.config.GlobalExceptionHandler;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-550 RS256 MockMvc RBAC tests running the real ADR-016 security chain in {@code jwt} mode.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentPricePolicySecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-550 amendment price policy API: RS256 RBAC and fail-closed 422")
class AmendmentPricePolicySecurityTest {

    private static final String EVALUATE_PATH = AmendmentPricePolicyController.PATH + "/evaluate";

    private static final String VALID_BODY = """
            {
              "currencyCode": "USD",
              "priceMode": "RETAIN_CONTRACTED",
              "quantity": 10,
              "contractedUnitPrice": 40.0000
            }
            """;

    private static final String UNPERMITTED_OVERRIDE_BODY = """
            {
              "currencyCode": "USD",
              "priceMode": "OVERRIDE",
              "quantity": 10,
              "legalOverridePermitted": false,
              "overrideActor": "vp-alice",
              "overrideReasonCode": "DEAL",
              "overrideValue": 30.0000,
              "approvalRef": "APR-1"
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            AmendmentPricePolicySecurityConfiguration.class,
            AmendmentPricePolicyController.class,
            AmendmentPricePolicyService.class,
            GlobalExceptionHandler.class
    })
    static class App {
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
    @DisplayName("anonymous caller receives 401 and roleless token receives 403")
    void anonymousIs401AndRolelessIs403() throws Exception {
        mvc.perform(post(EVALUATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isUnauthorized());

        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("norole").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("commercial roles and Internal.Invoke receive 200 on POST /evaluate and 422 on unpermitted OVERRIDE")
    void commercialRolesAndInternalInvokePass() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            mvc.perform(post(EVALUATE_PATH)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("u-" + role, role).bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(VALID_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.grossAmount").value(400.00))
                    .andExpect(jsonPath("$.data.traceDigest").isString());
        }

        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk());

        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(UNPERMITTED_OVERRIDE_BODY))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode")
                        .value(AmendmentPricePolicyService.OVERRIDE_LEGAL_PERMISSION_REQUIRED));

        String permittedOverrideWithoutVerifier = UNPERMITTED_OVERRIDE_BODY.replace(
                "\"legalOverridePermitted\": false", "\"legalOverridePermitted\": true");
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(permittedOverrideWithoutVerifier))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode")
                        .value(AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE));
    }

    @Test
    @DisplayName("other HTTP methods under /api/v1/pricing/amendments/** are Admin-only")
    void otherMethodsAreAdminOnly() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("u-" + role, role).bearer();
            mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(delete(AmendmentPricePolicyController.PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
        }
        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, internal))
                .andExpect(status().isForbidden());

        int adminStatus = mvc.perform(get(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").bearer()))
                .andReturn().getResponse().getStatus();
        assertThat(adminStatus).isNotEqualTo(401).isNotEqualTo(403);
    }
}
