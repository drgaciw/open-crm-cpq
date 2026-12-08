package com.opencrm.pricing.conversion;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-573 RS256 MockMvc RBAC tests running the real ADR-016 security chain in {@code jwt} mode.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConversionPricingSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-573 conversion pricing API: RS256 RBAC and fail-closed 422")
class ConversionPricingSecurityTest {

    private static final String EVALUATE_PATH = ConversionPricingController.PATH + "/evaluate";

    private static final String VALID_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-07-01",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 80,
              "quantityMappingRatio": 2,
              "relationshipVersion": 3,
              "priorAnnualMaintenanceSpend": 40000.00,
              "spendParityMultiple": 2.5
            }
            """;

    private static final String MISSING_MULTIPLE_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-07-01",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 80,
              "quantityMappingRatio": 2,
              "priorAnnualMaintenanceSpend": 40000.00
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            ConversionPricingSecurityConfiguration.class,
            ConversionPricingController.class,
            ConversionPricingService.class,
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

        String noRole = TestTokens.user("norole").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("commercial roles and Internal.Invoke receive 200 on POST /evaluate and 422 on missing multiple")
    void commercialRolesAndInternalInvokePass() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("user-" + role, role).bearer();
            mvc.perform(post(EVALUATE_PATH)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(VALID_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.targetQuantity").value(160))
                    .andExpect(jsonPath("$.data.grossAnnualAmount").value(100000.00))
                    .andExpect(jsonPath("$.data.netConversionAmount").value(100000.00))
                    .andExpect(jsonPath("$.data.traceDigest").isString());
        }

        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grossAnnualAmount").value(100000.00));

        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MISSING_MULTIPLE_BODY))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ConversionPricingService.SPEND_PARITY_MULTIPLE_REQUIRED));
    }

    @Test
    @DisplayName("other HTTP methods under /api/v1/pricing/conversions/** are 403 for non-Admin and pass RBAC for Admin")
    void otherMethodsAreAdminOnly() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("user-" + role, role).bearer();
            mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(delete(ConversionPricingController.PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(patch(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
        }

        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, internal))
                .andExpect(status().isForbidden());

        String admin = TestTokens.user("alice", "Admin").bearer();
        int adminGetStatus = mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, admin))
                .andReturn().getResponse().getStatus();
        assertThat(adminGetStatus).isNotEqualTo(401).isNotEqualTo(403);
    }
}
