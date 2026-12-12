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
import org.springframework.context.annotation.Import;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-1061 unit gap: with the flag off the SSP path is not served over HTTP, for every caller. */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = SspFlagOffHttpTest.App.class, initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.pricing.ssp.enabled=false"
})
class SspFlagOffHttpTest {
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
    void noSspBeansExistWhileTheFlagIsOff() {
        assertThat(context.getBeanNamesForType(SspController.class)).isEmpty();
        assertThat(context.getBeanNamesForType(SspResolver.class)).isEmpty();
        assertThat(context.getBeanNamesForType(SspProperties.class)).isEmpty();
    }

    @Test
    void unauthenticatedCallerIsRejectedAndNeverReachesSsp() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }
}
