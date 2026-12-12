package com.opencrm.quote.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.LineFact;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.QuoteFact;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.DealType;
import com.opencrm.quote.quote.QuoteStatus;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-501 & DRG-502 real RS256 security filter chain HTTP tests:
 * anonymous -> 401; unauthorized roles / service tokens / non-GET -> 403;
 * missing tid -> 403 TENANT_REQUIRED; authorized role with tid -> 200 strictly scoped to caller tenant.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteAnalyticsSecurityHttpTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("DRG-501 & DRG-502: quote analytics security chain & tenant isolation")
class QuoteAnalyticsSecurityHttpTest {

    private static final String CYCLE_STATS = "/api/v1/quotes/analytics/cycle-stats";
    private static final String EROSION_REPORT = "/api/v1/quotes/analytics/erosion-report";
    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private static final QuoteAnalyticsFactReader FACTS = Mockito.mock(QuoteAnalyticsFactReader.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, QuoteAnalyticsController.class})
    static class App implements WebMvcConfigurer {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        }

        @Bean
        QuoteAnalyticsService quoteAnalyticsService(ObjectMapper mapper) {
            return new QuoteAnalyticsService(FACTS, mapper);
        }

        @Override
        public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
            converters.add(0, new MappingJackson2HttpMessageConverter(objectMapper()));
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(FACTS);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("anonymous callers get 401 on both analytics routes")
    void anonymousIs401() throws Exception {
        mvc.perform(get(CYCLE_STATS)).andExpect(status().isUnauthorized());
        mvc.perform(get(EROSION_REPORT)).andExpect(status().isUnauthorized());
        verify(FACTS, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("roleless users, unrelated roles, and Internal.Invoke service tokens get 403 before handler runs")
    void unauthorizedRolesAndServiceTokensAre403() throws Exception {
        List<String> refusedTokens = List.of(
                TestTokens.user("nobody").tenant(TENANT_A).bearer(),
                TestTokens.user("reader", "InstalledBase.Read").tenant(TENANT_A).bearer(),
                TestTokens.user("weird", "NotARealRole").tenant(TENANT_A).bearer(),
                TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer()
        );
        for (String bearer : refusedTokens) {
            mvc.perform(get(CYCLE_STATS).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get(EROSION_REPORT).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
        }
        verify(FACTS, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("non-GET methods and unknown analytics subpaths are denied fail-closed even for Admin and CFO")
    void nonGetAndUnknownAnalyticsRoutesAreDenied() throws Exception {
        String admin = TestTokens.user("admin", "Admin").tenant(TENANT_A).bearer();
        String cfo = TestTokens.user("cfo", "CFO").tenant(TENANT_A).bearer();

        mvc.perform(post(CYCLE_STATS).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isForbidden());
        mvc.perform(delete(EROSION_REPORT).header(HttpHeaders.AUTHORIZATION, cfo)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/quotes/analytics/unknown").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
        verify(FACTS, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("authorized roles without a tenant claim get 403 TENANT_REQUIRED on both analytics endpoints")
    void missingTenantIs403TenantRequired() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String noTid = TestTokens.user("user-" + role, role).tenant("").bearer();
            mvc.perform(get(CYCLE_STATS).header(HttpHeaders.AUTHORIZATION, noTid))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(EROSION_REPORT).header(HttpHeaders.AUTHORIZATION, noTid))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verify(FACTS, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("authorized caller receives strictly tenant-scoped cycle stats and per-currency erosion report")
    void authorizedCallerGetsTenantScopedAnalytics() throws Exception {
        Instant created = Instant.parse("2026-04-01T00:00:00Z");
        Instant accepted = Instant.parse("2026-04-02T00:00:00Z");
        when(FACTS.findQuoteFacts(TENANT_A)).thenReturn(List.of(
                new QuoteFact(
                        1L, TENANT_A, QuoteStatus.ACCEPTED, DealType.NEW, "US", "USD",
                        ApprovalState.APPROVED, "DEAL_DESK", "rep-a", created, accepted, accepted,
                        new BigDecimal("1000.00"), new BigDecimal("200.00"), new BigDecimal("880.00"),
                        "{\"guidanceDiscountPercent\":5.0}",
                        List.of(new LineFact("SKU-1", "SAAS", null, null, 1,
                                new BigDecimal("1000.00"), new BigDecimal("1000.00"), BigDecimal.ZERO,
                                new BigDecimal("200.00"), new BigDecimal("800.00"), new BigDecimal("800.00"),
                                new BigDecimal("0.65"), null))),
                new QuoteFact(
                        2L, TENANT_A, QuoteStatus.ACCEPTED, DealType.RENEWAL, "EMEA", "EUR",
                        ApprovalState.APPROVED, "SALES_VP", "rep-b", created, accepted, accepted,
                        new BigDecimal("500.00"), new BigDecimal("50.00"), new BigDecimal("495.00"),
                        null,
                        List.of(new LineFact("SKU-2", "SUPPORT", null, null, 1,
                                new BigDecimal("500.00"), new BigDecimal("500.00"), BigDecimal.ZERO,
                                new BigDecimal("50.00"), new BigDecimal("450.00"), new BigDecimal("450.00"),
                                new BigDecimal("0.75"), null)))
        ));
        when(FACTS.findQuoteFacts(TENANT_B)).thenReturn(List.of());

        String tenantABearer = TestTokens.user("desk-a", "DealDesk").tenant(TENANT_A).bearer();
        String tenantBBearer = TestTokens.user("desk-b", "DealDesk").tenant(TENANT_B).bearer();

        mvc.perform(get(CYCLE_STATS).header(HttpHeaders.AUTHORIZATION, tenantABearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalQuotes").value(2))
                .andExpect(jsonPath("$.data.completedQuotes").value(2))
                .andExpect(jsonPath("$.data.overallCycleTime.avgHours").value(24.0))
                .andExpect(jsonPath("$.data.overallCycleTime.p50Hours").value(24.0))
                .andExpect(jsonPath("$.data.overallCycleTime.p95Hours").value(24.0));

        mvc.perform(get(EROSION_REPORT).header(HttpHeaders.AUTHORIZATION, tenantABearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalQuotes").value(2))
                .andExpect(jsonPath("$.data.mixedCurrenciesNeverSummed").value(true))
                .andExpect(jsonPath("$.data.currencies.length()").value(2))
                .andExpect(jsonPath("$.data.currencies[0].currency").value("EUR"))
                .andExpect(jsonPath("$.data.currencies[0].erosionScore").value(10.0))
                .andExpect(jsonPath("$.data.currencies[1].currency").value("USD"))
                .andExpect(jsonPath("$.data.currencies[1].erosionScore").value(15.0));

        // Tenant B sees zero quotes from Tenant A
        mvc.perform(get(EROSION_REPORT).header(HttpHeaders.AUTHORIZATION, tenantBBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalQuotes").value(0))
                .andExpect(jsonPath("$.data.currencies.length()").value(0));
    }
}
