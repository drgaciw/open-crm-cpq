package com.opencrm.quote.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampScheduleGuard;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1005: HTTP tests through the real RS256 security chain verifying role-scoped inbox SLA/escalation metadata,
 * refusal of client-supplied SLA/tier escalation attempts, and live tier sync on SLA-escalated approval decisions.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalInboxSlaHttpTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("DRG-1005: role-scoped inbox SLA/escalation metadata and live tier sync")
class ApprovalInboxSlaHttpTest {

    private static final Instant SERVER_SLA = Instant.parse("2026-12-10T18:00:00Z");
    private static final Instant ESCALATED_AT = Instant.parse("2026-12-09T18:00:00Z");

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalController.class, ApprovalMatrixController.class,
            GlobalExceptionHandler.class})
    static class App implements WebMvcConfigurer {
        @Bean QuotePoolPricing poolPricing() { return Mockito.mock(QuotePoolPricing.class); }
        @Bean QuoteRepository quoteRepository() { return Mockito.mock(QuoteRepository.class); }
        @Bean ApprovalRoutingClient approvalRoutingClient() { return Mockito.mock(ApprovalRoutingClient.class); }
        @Bean ApprovalRequestRepository approvalRequestRepository() {
            return Mockito.mock(ApprovalRequestRepository.class);
        }

        @Bean
        ApprovalService approvalService(ApprovalRequestRepository approvals, QuoteRepository quotes,
                                        ApprovalRoutingClient routing) {
            return new ApprovalService(approvals, quotes, routing, true, Mockito.mock(RampScheduleGuard.class));
        }

        @Bean
        ApprovalMatrixBff approvalMatrixBff(QuoteRepository quotes, ApprovalRoutingClient routing) {
            return new ApprovalMatrixBff(quotes, routing, QuotePolicyEvaluation.notConfigured());
        }

        @Override
        public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
            ObjectMapper mapper = new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            converters.add(0, new MappingJackson2HttpMessageConverter(mapper));
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired QuoteRepository quotes;
    @Autowired ApprovalRoutingClient routing;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(quotes, routing);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("GET /api/v1/quotes/approvals/inbox returns server SLA/escalation metadata and ignores client-supplied SLA")
    void inboxReturnsServerSlaAndIgnoresClientSuppliedSla() throws Exception {
        Quote quote = Quote.builder()
                .quoteNumber("Q-42")
                .status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING)
                .approvalTier("DEAL_DESK")
                .tenantId(TestTokens.TENANT)
                .build();
        quote.setId(42L);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TestTokens.TENANT)).thenReturn(Optional.of(quote));
        when(routing.listInbox(null)).thenReturn(List.of(
                RoutingApprovalDto.builder()
                        .id(901L)
                        .quoteId("42")
                        .approvalType("QUOTE")
                        .status("PENDING")
                        .approvalTier("SALES_VP")
                        .slaDeadline(SERVER_SLA)
                        .escalatedFromTier("DEAL_DESK")
                        .escalatedAt(ESCALATED_AT)
                        .escalationPath("DEAL_DESK->SALES_VP->CFO")
                        .build()));

        mvc.perform(get("/api/v1/quotes/approvals/inbox")
                        .param("slaDeadline", "2099-01-01T00:00:00Z")
                        .param("escalatedFromTier", "FAKE_TIER")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("vp-1", "SalesVP").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(901))
                .andExpect(jsonPath("$.data[0].approvalTier").value("SALES_VP"))
                .andExpect(jsonPath("$.data[0].slaDeadline").value("2026-12-10T18:00:00Z"))
                .andExpect(jsonPath("$.data[0].escalatedFromTier").value("DEAL_DESK"))
                .andExpect(jsonPath("$.data[0].escalatedAt").value("2026-12-09T18:00:00Z"))
                .andExpect(jsonPath("$.data[0].escalationPath").value("DEAL_DESK->SALES_VP->CFO"));

        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        verify(quotes).save(quote);
    }

    @Test
    @DisplayName("GET /api/v1/quotes/approvals/inbox?tier=CFO refuses DealDesk caller with 403 APPROVER_ROLE_REQUIRED")
    void inboxRefusesTierWideningAttempt() throws Exception {
        mvc.perform(get("/api/v1/quotes/approvals/inbox")
                        .param("tier", "CFO")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("APPROVER_ROLE_REQUIRED"));

        verify(routing, never()).listInbox(any());
    }

    @Test
    @DisplayName("POST /api/v1/quotes/approvals/{id}/approve succeeds for SalesVP on SLA-escalated row without stale-tier 403")
    void approveEscalatedRowSucceedsForEscalatedTierWithoutStale403() throws Exception {
        Quote quote = Quote.builder()
                .quoteNumber("Q-42")
                .status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING)
                .approvalTier("DEAL_DESK")
                .tenantId(TestTokens.TENANT)
                .build();
        quote.setId(42L);
        quote.setVersion(5L);
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TestTokens.TENANT)).thenReturn(Optional.of(quote));
        when(quotes.save(quote)).thenReturn(quote);

        RoutingApprovalDto escalatedPending = RoutingApprovalDto.builder()
                .id(901L)
                .quoteId("42")
                .approvalType("QUOTE")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .slaDeadline(SERVER_SLA)
                .escalatedFromTier("DEAL_DESK")
                .escalatedAt(ESCALATED_AT)
                .escalationPath("DEAL_DESK->SALES_VP->CFO")
                .build();
        RoutingApprovalDto escalatedApproved = RoutingApprovalDto.builder()
                .id(901L)
                .quoteId("42")
                .approvalType("QUOTE")
                .status("APPROVED")
                .approvalTier("SALES_VP")
                .approverId(TestTokens.oidOf("vp-1"))
                .approvedAt(Instant.parse("2026-12-09T19:00:00Z"))
                .slaDeadline(SERVER_SLA)
                .escalatedFromTier("DEAL_DESK")
                .escalatedAt(ESCALATED_AT)
                .escalationPath("DEAL_DESK->SALES_VP->CFO")
                .build();
        when(routing.getById(901L)).thenReturn(escalatedPending);
        when(routing.approve(901L, "escalated grant", 5L)).thenReturn(escalatedApproved);
        when(routing.getByQuoteId(42L)).thenReturn(List.of(escalatedApproved));

        mvc.perform(post("/api/v1/quotes/approvals/901/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comments\":\"escalated grant\"}")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("vp-1", "SalesVP").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tier").value("SALES_VP"))
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.slaDeadline").value("2026-12-10T18:00:00Z"))
                .andExpect(jsonPath("$.data.escalatedFromTier").value("DEAL_DESK"))
                .andExpect(jsonPath("$.data.escalatedAt").value("2026-12-09T18:00:00Z"))
                .andExpect(jsonPath("$.data.escalationPath").value("DEAL_DESK->SALES_VP->CFO"));

        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }
}
