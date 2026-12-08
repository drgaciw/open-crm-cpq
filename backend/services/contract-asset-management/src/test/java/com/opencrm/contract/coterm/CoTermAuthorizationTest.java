package com.opencrm.contract.coterm;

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
 * RS256 MockMvc RBAC tests for DRG-554 {@link CoTermController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CoTermAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class CoTermAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BODY = """
            {
              "coTermMode": "LATEST_END",
              "agreements": [
                {"agreementId": "11111111-1111-4111-8111-111111111111", "currentEndDate": "2026-09-30"},
                {"agreementId": "22222222-2222-4222-8222-222222222222", "currentEndDate": "2026-12-31"}
              ]
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            CoTermSecurityConfiguration.class,
            CoTermPolicyService.class,
            CoTermController.class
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
    void anonymousIs401RolelessIs403AndCommercialEvaluates() throws Exception {
        String path = "/api/v1/contracts/coterm/evaluate";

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
                .andExpect(jsonPath("$.data.resolvedCoTermEndDate").value("2026-12-31"))
                .andExpect(jsonPath("$.data.agreementMergePerformed").value(false))
                .andExpect(jsonPath("$.data.subscriptionsRetargeted").value(false))
                .andExpect(jsonPath("$.data.sourceAgreementActiveReference").value(true));
    }
}
