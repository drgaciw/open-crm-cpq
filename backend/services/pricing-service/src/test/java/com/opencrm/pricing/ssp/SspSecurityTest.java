package com.opencrm.pricing.ssp;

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
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = SspSecurityTest.App.class, initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.pricing.ssp.enabled=true",
        "opencrm.pricing.ssp.releases[0].tenant-id=aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        "opencrm.pricing.ssp.releases[0].version=v1",
        "opencrm.pricing.ssp.releases[0].finance-approved=true",
        "opencrm.pricing.ssp.releases[0].approval-ref=FIN-1",
        "opencrm.pricing.ssp.releases[0].entries[0].product-external-id=license",
        "opencrm.pricing.ssp.releases[0].entries[0].unit=seat",
        "opencrm.pricing.ssp.releases[0].entries[0].currency-code=USD",
        "opencrm.pricing.ssp.releases[0].entries[0].valid-from=2026-01-01",
        "opencrm.pricing.ssp.releases[0].entries[0].ssp=600.00",
        "opencrm.pricing.ssp.releases[0].entries[0].source=study-A"
})
class SspSecurityTest {
    private static final String A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String PATH = "/api/v1/pricing/ssp/resolve";
    private static final String BODY = """
            {"contractId":"C1","revision":0,"currencyCode":"USD",
             "inputs":{"version":"v1","asOfDate":"2026-03-01",
               "obligations":[{"obligationId":"o1","productExternalId":"license","unit":"seat"}]}}
            """;

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, SspSecurityConfiguration.class, SspController.class,
            SspResolver.class, GlobalExceptionHandler.class})
    static class App {}

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @Test
    void disabledByDefault() {
        new ApplicationContextRunner().withUserConfiguration(SspSecurityConfiguration.class,
                SspResolver.class, SspController.class).run(ctx -> assertThat(ctx).hasNotFailed()
                .doesNotHaveBean(SspController.class).doesNotHaveBean(SspResolver.class)
                .doesNotHaveBean(SspProperties.class).doesNotHaveBean("sspSecurityRules"));
    }

    @Test
    void invalidCatalogueOnlyPreventsStartupWhenEnabled() {
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(SspSecurityConfiguration.class, SspResolver.class, SspController.class)
                .withPropertyValues("opencrm.pricing.ssp.releases[0].tenant-id=" + A,
                        "opencrm.pricing.ssp.releases[0].version=v1",
                        "opencrm.pricing.ssp.releases[0].finance-approved=true"); // missing approval reference
        runner.withPropertyValues("opencrm.pricing.ssp.enabled=false")
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(SspProperties.class));
        runner.withPropertyValues("opencrm.pricing.ssp.enabled=true").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasStackTraceContaining("evidence of approval");
        });
    }

    @Test
    void onlyFinanceAdminAndInternalCanReadEvidence() throws Exception {
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP"}) {
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.user("u", role).tenant(A).bearer())
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").doesNotExist());
        }
        for (String token : new String[]{TestTokens.user("finance", "CFO").tenant(A).bearer(),
                TestTokens.user("admin", "Admin").tenant(A).bearer(),
                TestTokens.service("bc11", "Internal.Invoke").tenant(A).bearer()}) {
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.lines[0].ssp").value(600))
                    .andExpect(jsonPath("$.data.lines[0].source").value("study-A"))
                    .andExpect(jsonPath("$.data.basisId").isNotEmpty())
                    .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                    .andExpect(jsonPath("$.data.lines[0].netPrice").doesNotExist());
        }
    }

    @Test
    void tenantComesOnlyFromJwtAndMissingSspHasNoPartialEvidence() throws Exception {
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.user("u", "CFO").tenant(" ").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.user("u", "CFO").tenant(B).bearer())
                        .param("tenantId", A).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FINANCE_SSP_MISSING"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void inconsistentRevisionAndOriginalReturn422NotAFinanceHold() throws Exception {
        String token = TestTokens.user("u", "CFO").tenant(A).bearer();
        String original = """
                "original":{"basisId":"%s","inputs":{"version":"v1","asOfDate":"2026-03-01",
                  "obligations":[{"obligationId":"o1","productExternalId":"license","unit":"seat"}]}},
                """.formatted("0".repeat(64));
        for (String body : new String[]{BODY.replace("\"revision\":0", "\"revision\":1"),
                BODY.replace("\"inputs\":", original + "\"inputs\":")}) {
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("SSP_INVALID_REVISION"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    void rejectsMalformedOrUnpinnedInput() throws Exception {
        String token = TestTokens.user("u", "CFO").tenant(A).bearer();
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY.replace("v1", " ")))
                .andExpect(status().isUnprocessableContent());
    }
}
