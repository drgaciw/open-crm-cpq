package com.opencrm.pricing.ssp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.web.CorrelationIdAutoConfiguration;
import com.opencrm.common.web.CorrelationIdFilter;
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
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-1061 / DRG-1099: with the flag off the SSP path is not served over HTTP, for every caller. */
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
    private static final String UNRELATED_MISSING_PATH = "/api/v1/pricing/nonexistent-route/internal-probe-999";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String BODY = """
            {"contractId":"C1","revision":0,"currencyCode":"USD",
             "inputs":{"version":"v1","asOfDate":"2026-03-01",
               "obligations":[{"obligationId":"o1","productExternalId":"license","unit":"seat"}]}}
            """;

    @ImportAutoConfiguration({
            JacksonAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class,
            WebMvcAutoConfiguration.class,
            CorrelationIdAutoConfiguration.class,
            OpenCrmSecurityAutoConfiguration.class
    })
    @Import({TestJwtDecoderConfiguration.class, SspSecurityConfiguration.class, SspController.class,
            SspResolver.class, GlobalExceptionHandler.class})
    static class App {}

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        FilterRegistrationBean<CorrelationIdFilter> correlationRegistration =
                context.getBean("correlationIdFilterRegistration", FilterRegistrationBean.class);
        Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationRegistration.getFilter(), securityFilter)
                .build();
    }

    @Test
    void noSspBeansExistWhileTheFlagIsOff() {
        assertThat(context.getBeanNamesForType(SspController.class)).isEmpty();
        assertThat(context.getBeanNamesForType(SspResolver.class)).isEmpty();
        assertThat(context.getBeanNamesForType(SspProperties.class)).isEmpty();
        assertThat(context.containsBean("sspSecurityRules")).isFalse();
    }

    @Test
    void unauthenticatedCallerIsRejectedAndNeverReachesSsp() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void everyRoleGetsNoSspDataWhileTheFlagIsOff() throws Exception {
        Map<String, String> roleTokens = new LinkedHashMap<>();
        roleTokens.put("CFO", TestTokens.user("cfo-user", "CFO").bearer());
        roleTokens.put("Admin", TestTokens.user("admin-user", "Admin").bearer());
        roleTokens.put("Internal.Invoke", TestTokens.service("quote-service", "Internal.Invoke").bearer());
        roleTokens.put("CPQ.User", TestTokens.user("cpq-user", "CPQ.User").bearer());
        roleTokens.put("DealDesk", TestTokens.user("dealdesk-user", "DealDesk").bearer());
        roleTokens.put("SalesVP", TestTokens.user("salesvp-user", "SalesVP").bearer());

        for (Map.Entry<String, String> entry : roleTokens.entrySet()) {
            String role = entry.getKey();
            String traceId = "ssp-flag-off-" + role.replace('.', '-').toLowerCase();

            MvcResult result = mvc.perform(post(PATH)
                            .header(HttpHeaders.AUTHORIZATION, entry.getValue())
                            .header(CorrelationIdFilter.HEADER, traceId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(header().string(CorrelationIdFilter.HEADER, traceId))
                    .andReturn();

            int status = result.getResponse().getStatus();
            String responseBody = result.getResponse().getContentAsString();

            assertThat(status)
                    .as("role %s must receive 403 or 404 (never 500 or 2xx) while SSP flag is off", role)
                    .isIn(403, 404);
            assertThat(responseBody)
                    .doesNotContain("/api/v1/pricing/ssp/resolve")
                    .doesNotContain("ssp/resolve")
                    .doesNotContain("NoResourceFoundException")
                    .doesNotContain("NoHandlerFoundException")
                    .doesNotContain("at com.opencrm")
                    .doesNotContain("basisId")
                    .doesNotContain("obligations")
                    .doesNotContain("allocations")
                    .doesNotContain("license");

            if (status == 403) {
                if (!responseBody.isBlank()) {
                    JsonNode json = OBJECT_MAPPER.readTree(responseBody);
                    assertThat(json.has("data"))
                            .as("role %s 403 response must not contain a data field", role)
                            .isFalse();
                }
            } else {
                assertThat(responseBody)
                        .as("role %s 404 response must carry sanitized JSON error body", role)
                        .isNotBlank();
                JsonNode json = OBJECT_MAPPER.readTree(responseBody);
                assertThat(json.isObject()).isTrue();
                assertThat(json.has("success") && json.get("success").isBoolean() && !json.get("success").booleanValue())
                        .as("role %s 404 response must have success=false", role)
                        .isTrue();
                assertThat(json.path("errorCode").asText()).isEqualTo("RESOURCE_NOT_FOUND");
                assertThat(json.path("message").asText()).isEqualTo("Resource not found");
                assertThat(json.path("traceId").asText()).isEqualTo(traceId);
                assertThat(json.has("data"))
                        .as("role %s 404 response must not contain a data field", role)
                        .isFalse();
                List<String> fields = new ArrayList<>();
                json.fieldNames().forEachRemaining(fields::add);
                assertThat(fields)
                        .as("role %s 404 response must expose only sanitized error fields", role)
                        .containsExactlyInAnyOrder("success", "message", "errorCode", "traceId", "timestamp");
            }
        }
    }

    @Test
    void unrelatedMissingRouteReturnsSanitized404Not500() throws Exception {
        String traceId = "missing-route-trace-001";
        MvcResult result = mvc.perform(get(UNRELATED_MISSING_PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin-user", "Admin").bearer())
                        .header(CorrelationIdFilter.HEADER, traceId))
                .andExpect(status().isNotFound())
                .andExpect(header().string(CorrelationIdFilter.HEADER, traceId))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Resource not found"))
                .andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("nonexistent-route")
                .doesNotContain("internal-probe-999")
                .doesNotContain("NoResourceFoundException")
                .doesNotContain("NoHandlerFoundException")
                .doesNotContain("at com.opencrm");

        String postTraceId = "missing-route-trace-002";
        MvcResult postResult = mvc.perform(post(UNRELATED_MISSING_PATH + "?secret=leak-check")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("cfo-user", "CFO").bearer())
                        .header(CorrelationIdFilter.HEADER, postTraceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sensitive\":\"do-not-echo\"}"))
                .andExpect(status().isNotFound())
                .andExpect(header().string(CorrelationIdFilter.HEADER, postTraceId))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Resource not found"))
                .andExpect(jsonPath("$.traceId").value(postTraceId))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertThat(postResult.getResponse().getContentAsString())
                .doesNotContain("nonexistent-route")
                .doesNotContain("internal-probe-999")
                .doesNotContain("leak-check")
                .doesNotContain("do-not-echo")
                .doesNotContain("NoResourceFoundException")
                .doesNotContain("NoHandlerFoundException")
                .doesNotContain("at com.opencrm");

        mvc.perform(get(UNRELATED_MISSING_PATH))
                .andExpect(status().isUnauthorized());
    }
}
