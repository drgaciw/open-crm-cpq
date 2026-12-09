package com.opencrm.pricing.arrbridge;

import com.opencrm.pricing.config.GlobalExceptionHandler;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-575 {@link ArrBridgeController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ArrBridgeAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class ArrBridgeAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BODY = """
            {
              "operation": "RENEWAL",
              "currencyCode": "USD",
              "lines": [
                {
                  "lineRef": "L-1",
                  "lineKind": "RECURRING",
                  "currencyCode": "USD",
                  "renewalDisposition": "RENEW",
                  "priorAnnualizedUnitPrice": 100.00,
                  "priorQuantity": 10,
                  "newAnnualizedUnitPrice": 108.00,
                  "newQuantity": 12
                }
              ]
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            ArrBridgeSecurityConfiguration.class,
            ArrBridgeCalculatorService.class,
            ArrBridgeController.class
    })
    static class App {
        @Bean
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-12-08T15:00:00Z"), ZoneOffset.UTC);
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
    void anonymousIs401RolelessIs403CommercialAndInternalEvaluate() throws Exception {
        String path = ArrBridgeController.PATH + "/evaluate";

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
                .andExpect(jsonPath("$.data.rollup.base").value(1000.0))
                .andExpect(jsonPath("$.data.rollup.priceEffect").value(80.0))
                .andExpect(jsonPath("$.data.rollup.qtyEffect").value(216.0))
                .andExpect(jsonPath("$.data.rollup.endingArr").value(1296.0))
                .andExpect(jsonPath("$.data.crmPushPerformed").value(false));

        mvc.perform(post(path)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        mvc.perform(delete(ArrBridgeController.PATH + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isForbidden());
    }
}
