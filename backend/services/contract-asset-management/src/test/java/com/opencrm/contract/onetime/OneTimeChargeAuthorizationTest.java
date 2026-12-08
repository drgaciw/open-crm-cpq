package com.opencrm.contract.onetime;

import com.opencrm.contract.config.GlobalExceptionHandler;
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

/**
 * RS256 MockMvc RBAC tests for DRG-572 {@link OneTimeChargeController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = OneTimeChargeAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class OneTimeChargeAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BODY = """
            {
              "chargeType": "ONE_TIME",
              "actionCode": "ADD",
              "contractEffectiveDate": "2026-06-01",
              "servicePeriodStart": "2026-05-01",
              "servicePeriodEnd": "2026-05-31",
              "quantity": 1,
              "unitPrice": 250.00,
              "currencyCode": "USD",
              "productExternalId": "SKU-PS-01"
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            OneTimeChargeSecurityConfiguration.class,
            OneTimeChargeLineValidator.class,
            OneTimeChargeService.class,
            OneTimeChargeController.class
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
    void anonymousIs401RolelessIs403AndCommercialValidates() throws Exception {
        String path = "/api/v1/contracts/one-time-charges/validate";

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());

        mvc.perform(post(path)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("nobody").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post(path)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contractVersion").value("1.0"))
                .andExpect(jsonPath("$.data.outboundDispatchEnabled").value(false))
                .andExpect(jsonPath("$.data.chargeType").value("ONE_TIME"))
                .andExpect(jsonPath("$.data.retroactiveServicePeriod").value(true));
    }
}
