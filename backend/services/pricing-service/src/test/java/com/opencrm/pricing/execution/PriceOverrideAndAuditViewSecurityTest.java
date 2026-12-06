package com.opencrm.pricing.execution;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-972: price overrides on execute are for reviewer roles only, and the audit read is cost-free for everyone but
 * Admin. Runs the real chain with signed tokens in front of the real controller; only the service is a mock.
 * Pricing stores no tenant data, so the other-tenant case checks that a {@code tid} claim never stands in for a role.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PriceOverrideAndAuditViewSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-972 price override gate and cost-free audit view through the real chain")
class PriceOverrideAndAuditViewSecurityTest {

    private static final String EXECUTE = "/api/v1/pricing/execute";
    private static final String AUDIT = "/api/v1/pricing/audit/Q-1";
    private static final String WITH_OVERRIDE = """
            {"customerExternalId":"C-1","region":"NA","currency":"USD","quoteExternalId":"Q-1",
             "lineItems":[{"productExternalId":"P-1","quantity":1,"listPriceOverride":1.00}]}""";
    private static final String WITHOUT_OVERRIDE = """
            {"customerExternalId":"C-1","region":"NA","currency":"USD","quoteExternalId":"Q-1",
             "lineItems":[{"productExternalId":"P-1","quantity":1}]}""";
    private static final String[] COST_KEYS = {"unitCost", "marginFraction", "estimatedMarginPct", "costAsOf",
            "marginGovernance", "components", "quoteMarginFraction", "costBasisAsOf", "\"cost\""};

    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, PricingExecutionController.class, PriceOverridePolicy.class,
            PricingAuditViews.class, GlobalExceptionHandler.class})
    @ComponentScan(basePackages = "com.opencrm.pricing", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
    }

    @Autowired
    private WebApplicationContext context;
    @MockitoBean
    private PricingExecutionService service;
    @MockitoBean
    private WaterfallExplainService waterfallExplainService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(service);
        when(service.execute(any())).thenReturn(PricingResult.builder().success(true).build());
        when(service.getAuditTrail("Q-1")).thenReturn(List.of(costBasisAudit()));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private static PricingAuditLog costBasisAudit() {
        return PricingAuditLog.builder().id(7L).uuid("u-7").quoteExternalId("Q-1").customerExternalId("C-1")
                .inputSnapshot("{\"quoteExternalId\":\"Q-1\"}")
                .outputSnapshot("{\"success\":true,\"financialMetrics\":{\"tcv\":100,\"estimatedMarginPct\":41.5,"
                        + "\"marginFraction\":0.415,\"marginSource\":\"cost-basis\"},\"lineResults\":[{\"finalPrice\":100,"
                        + "\"metadata\":{\"margin\":{\"cost\":58.5,\"unitCost\":{\"unitCost\":5.85}},"
                        + "\"marginGovernance\":{\"marginFraction\":0.415}}}]}")
                .waterfallTrace("{\"margin\":{\"source\":\"cost-basis\",\"lines\":[{\"cost\":58.5,"
                        + "\"unitCost\":{\"unitCost\":5.85,\"components\":{\"DIRECT\":5.85}}}]},"
                        + "\"waterfall\":{\"basePrice\":100,\"netPrice\":100,\"steps\":[{\"stepType\":\"LIST_PRICE\","
                        + "\"amount\":100}]}}")
                .executedAt(Instant.parse("2026-12-06T10:00:00Z")).executedBy("someone")
                .configHash("h").priceBookVersion("pb1").procedureVersion("pr1").build();
    }

    private String bearer(String role) {
        return TestTokens.user("bob", role).bearer();
    }

    private int execute(String bearer, String body) throws Exception {
        var request = post(EXECUTE).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("an override from a seller or a service token is 403 and prices nothing")
    void overrideRefused() throws Exception {
        assertThat(execute(bearer("CPQ.User"), WITH_OVERRIDE)).isEqualTo(403);
        assertThat(execute(TestTokens.service("quote-service", "Internal.Invoke").bearer(), WITH_OVERRIDE))
                .isEqualTo(403);
        verify(service, never()).execute(any());
    }

    @Test
    @DisplayName("an override from DealDesk, SalesVP, CFO or Admin is accepted")
    void overrideAllowed() throws Exception {
        for (String role : new String[]{"DealDesk", "SalesVP", "CFO", "Admin"}) {
            assertThat(execute(bearer(role), WITH_OVERRIDE)).as(role).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("execute without an override is unchanged for sellers and service tokens")
    void noOverrideUnchanged() throws Exception {
        assertThat(execute(bearer("CPQ.User"), WITHOUT_OVERRIDE)).isEqualTo(200);
        assertThat(execute(TestTokens.service("quote-service", "Internal.Invoke").bearer(), WITHOUT_OVERRIDE))
                .isEqualTo(200);
    }

    @Test
    @DisplayName("anonymous is 401, a role-less token and another tenant's token are 403, with or without an override")
    void chainStillRefuses() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        for (String body : new String[]{WITH_OVERRIDE, WITHOUT_OVERRIDE}) {
            assertThat(execute(null, body)).isEqualTo(401);
            assertThat(execute(TestTokens.user("bob").bearer(), body)).isEqualTo(403);
            assertThat(execute(other, body)).isEqualTo(403);
        }
        verify(service, never()).execute(any());
    }

    private static String body(String lines) {
        return "{\"customerExternalId\":\"C-1\",\"region\":\"NA\",\"currency\":\"USD\",\"quoteExternalId\":\"Q-1\","
                + "\"lineItems\":" + lines + "}";
    }

    @Test
    @DisplayName("any non-null override value is an override: zero, negative, and on a second line are 403 for a seller")
    void overrideDetectionPinned() throws Exception {
        String seller = bearer("CPQ.User");
        for (String lines : new String[]{
                "[{\"productExternalId\":\"P-1\",\"quantity\":1,\"listPriceOverride\":0}]",
                "[{\"productExternalId\":\"P-1\",\"quantity\":1,\"listPriceOverride\":-5.00}]",
                "[{\"productExternalId\":\"P-1\",\"quantity\":1},"
                        + "{\"productExternalId\":\"P-2\",\"quantity\":1,\"listPriceOverride\":1}]"}) {
            assertThat(execute(seller, body(lines))).as(lines).isEqualTo(403);
            assertThat(execute(bearer("DealDesk"), body(lines))).as("reviewer " + lines).isEqualTo(200);
        }
        verify(service, Mockito.times(3)).execute(any());
    }

    @Test
    @DisplayName("a null override, null lines and a null element are not overrides: the gate does not refuse them")
    void nullsAreNotOverrides() throws Exception {
        String seller = bearer("CPQ.User");
        assertThat(execute(seller, body("[{\"productExternalId\":\"P-1\",\"quantity\":1,\"listPriceOverride\":null}]")))
                .isEqualTo(200);
        for (String lines : new String[]{"null", "[null]", "[null,{\"productExternalId\":\"P-1\",\"quantity\":1}]"}) {
            assertThat(execute(seller, body(lines))).as(lines).isNotEqualTo(403);
        }
    }

    private String audit(String bearer) throws Exception {
        MvcResult result = mvc.perform(get(AUDIT).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andReturn();
        return result.getResponse().getContentAsString();
    }

    @Test
    @DisplayName("the audit read for every commercial role and a service token carries no cost data")
    void auditWithoutCost() throws Exception {
        List<String> bearers = List.of(bearer("CPQ.User"), bearer("DealDesk"), bearer("SalesVP"), bearer("CFO"),
                TestTokens.service("quote-service", "Internal.Invoke").bearer());
        for (String bearer : bearers) {
            String body = audit(bearer);
            for (String key : COST_KEYS) {
                assertThat(body).as("cost key " + key).doesNotContain(key);
            }
            // The fields quote-service's evidence chain and the UI model read, and the recorded waterfall, remain.
            assertThat(body).contains("\"id\":7", "\"configHash\":\"h\"", "\"priceBookVersion\":\"pb1\"",
                    "\"procedureVersion\":\"pr1\"", "executedAt", "LIST_PRICE", "tcv");
        }
    }

    @Test
    @DisplayName("Admin keeps the full audit record, cost data included")
    void adminKeepsFullRecord() throws Exception {
        String body = audit(bearer("Admin"));
        assertThat(body).contains("unitCost", "marginFraction", "cost-basis");
    }

    @Test
    @DisplayName("audit: anonymous 401, role-less 403 on GET, HEAD and trailing slash, another tenant's role-less token 403")
    void auditChain() throws Exception {
        assertThat(mvc.perform(get(AUDIT)).andReturn().getResponse().getStatus()).isEqualTo(401);
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        for (String bearer : new String[]{TestTokens.user("bob").bearer(), other}) {
            mvc.perform(get(AUDIT).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
            mvc.perform(head(AUDIT).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
            mvc.perform(get(AUDIT + "/").header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
        }
    }
}
