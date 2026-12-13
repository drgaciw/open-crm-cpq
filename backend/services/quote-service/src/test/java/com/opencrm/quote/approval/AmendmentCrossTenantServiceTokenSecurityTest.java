package com.opencrm.quote.approval;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.quote.client.AmendmentRoutingView;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteController;
import com.opencrm.quote.quote.QuoteMapper;
import com.opencrm.quote.quote.QuoteNumberGenerator;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.RampScheduleTestSupport;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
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

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1037: proves through the real RS256 Spring Security chain that a cross-tenant service token
 * receives HTTP 404 on quote-service amendment endpoints (both the amendment quote-read endpoint
 * used by approval-routing and the amendment-approvals BFF endpoints), without leaking quote
 * existence or invoking downstream approval-routing.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentCrossTenantServiceTokenSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("DRG-1037: cross-tenant service token gets HTTP 404 on quote-service amendment endpoints")
class AmendmentCrossTenantServiceTokenSecurityTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final Long QUOTE_ID = 77L;
    private static final Long APPROVAL_ID = 901L;

    private static final QuoteRepository QUOTES = Mockito.mock(QuoteRepository.class);
    private static final ApprovalRoutingClient ROUTING = Mockito.mock(ApprovalRoutingClient.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            AmendmentApprovalBffController.class,
            QuoteController.class
    })
    static class App {
        @Bean QuotePoolPricing poolPricing() { return Mockito.mock(QuotePoolPricing.class); }
        @Bean
        QuotePolicyEvaluation quotePolicyEvaluation() {
            return QuotePolicyEvaluation.notConfigured();
        }

        @Bean
        com.opencrm.quote.quote.QuoteContinuationService quoteContinuationService() {
            return Mockito.mock(com.opencrm.quote.quote.QuoteContinuationService.class);
        }

        @Bean
        AmendmentApprovalBff amendmentApprovalBff() {
            return new AmendmentApprovalBff(QUOTES, ROUTING, new CurrentActor("service:quote-service", false));
        }

        @Bean
        QuoteService quoteService() {
            QuoteLineItemRepository lines = Mockito.mock(QuoteLineItemRepository.class);
            OutboxEventPublisher outbox = Mockito.mock(OutboxEventPublisher.class);
            return new QuoteService(
                    QUOTES,
                    Mappers.getMapper(QuoteMapper.class),
                    Mockito.mock(QuoteNumberGenerator.class),
                    Mockito.mock(QuoteEventPublisher.class),
                    lines,
                    Mockito.mock(PricingServiceClient.class),
                    Mockito.mock(ProductServiceClient.class),
                    new ObjectMapper(),
                    outbox,
                    new CurrentActor("service:quote-service", false),
                    RampScheduleTestSupport.guard(lines, outbox));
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
        Mockito.reset(QUOTES, ROUTING);

        Quote tenantAQuote = Quote.builder()
                .quoteNumber("Q-AMEND-77")
                .tenantId(TENANT_A)
                .customerExternalId("acct-a")
                .build();
        tenantAQuote.setId(QUOTE_ID);

        when(QUOTES.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, TENANT_A)).thenReturn(Optional.of(tenantAQuote));
        when(QUOTES.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, TENANT_B)).thenReturn(Optional.empty());
        when(ROUTING.listAmendmentApprovals(String.valueOf(QUOTE_ID))).thenReturn(List.of(
                AmendmentRoutingView.builder()
                        .id(APPROVAL_ID)
                        .quoteId(String.valueOf(QUOTE_ID))
                        .approvalType("CONTRACT_MODIFICATION")
                        .status("PENDING")
                        .approvalTier("SALES_VP")
                        .build()));
    }

    @Test
    @DisplayName("Cross-tenant Internal.Invoke service token gets 404 on GET /api/v1/quotes/{id}; same-tenant gets 200")
    void crossTenantServiceTokenGets404OnAmendmentQuoteRead() throws Exception {
        String foreignService = TestTokens.service("approval-routing", "Internal.Invoke").tenant(TENANT_B).bearer();
        String ownService = TestTokens.service("approval-routing", "Internal.Invoke").tenant(TENANT_A).bearer();

        mvc.perform(get("/api/v1/quotes/{id}", QUOTE_ID)
                        .header(HttpHeaders.AUTHORIZATION, foreignService))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/quotes/{id}", QUOTE_ID)
                        .header(HttpHeaders.AUTHORIZATION, ownService))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(QUOTE_ID))
                .andExpect(jsonPath("$.data.customerExternalId").value("acct-a"));
    }

    @Test
    @DisplayName("Cross-tenant service token gets 404 across amendment-approvals list, approve, and reject without calling routing")
    void crossTenantServiceTokenGets404OnAmendmentApprovalEndpoints() throws Exception {
        String foreignListService = TestTokens.service("approval-routing", "CPQ.User").tenant(TENANT_B).bearer();
        String foreignReviewerService = TestTokens.service("approval-routing", "SalesVP").tenant(TENANT_B).bearer();

        mvc.perform(get("/api/v1/quotes/{quoteId}/amendment-approvals", QUOTE_ID)
                        .header(HttpHeaders.AUTHORIZATION, foreignListService))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", QUOTE_ID, APPROVAL_ID)
                        .header(HttpHeaders.AUTHORIZATION, foreignReviewerService)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"cross-tenant\"}"))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject", QUOTE_ID, APPROVAL_ID)
                        .header(HttpHeaders.AUTHORIZATION, foreignReviewerService)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"cross-tenant\"}"))
                .andExpect(status().isNotFound());

        verify(ROUTING, never()).listAmendmentApprovals(any());
        verify(ROUTING, never()).approveAmendment(any(), any(), any());
        verify(ROUTING, never()).rejectAmendment(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Plain Internal.Invoke service token without commercial role is 403 on amendment-approvals; missing tid is 403 TENANT_REQUIRED")
    void internalOnlyAndMissingTenantRefusedFailClosed() throws Exception {
        String internalOnly = TestTokens.service("approval-routing", "Internal.Invoke").tenant(TENANT_B).bearer();
        String noTenantService = TestTokens.service("approval-routing", "Internal.Invoke").tenant("").bearer();

        mvc.perform(get("/api/v1/quotes/{quoteId}/amendment-approvals", QUOTE_ID)
                        .header(HttpHeaders.AUTHORIZATION, internalOnly))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/quotes/{id}", QUOTE_ID)
                        .header(HttpHeaders.AUTHORIZATION, noTenantService))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
    }

    @Test
    @DisplayName("DRG-1035: malformed, zero, negative, whitespace, or traversal quoteIds return 400 across GET, approve, and reject without DB or routing calls")
    void malformedQuoteIdsReturn400AcrossAmendmentEndpoints() throws Exception {
        String reviewer = TestTokens.user("vp-1", "SalesVP").tenant(TENANT_A).bearer();
        Mockito.clearInvocations(QUOTES, ROUTING);

        for (String badQuoteId : new String[]{"0", "-1", "abc", "123$drop", "12 34", "9".repeat(65)}) {
            mvc.perform(get("/api/v1/quotes/{quoteId}/amendment-approvals", badQuoteId)
                            .header(HttpHeaders.AUTHORIZATION, reviewer))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"));

            mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", badQuoteId, APPROVAL_ID)
                            .header(HttpHeaders.AUTHORIZATION, reviewer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"comment\":\"ok\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"));

            mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject", badQuoteId, APPROVAL_ID)
                            .header(HttpHeaders.AUTHORIZATION, reviewer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"bad\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"));
        }

        // Semicolon and path-traversal segments are rejected with 400 before reaching DB or routing
        for (String firewallSegment : new String[]{"123;drop", ".."}) {
            for (var req : List.of(
                    get("/api/v1/quotes/{quoteId}/amendment-approvals", firewallSegment),
                    post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", firewallSegment, APPROVAL_ID)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"ok\"}"),
                    post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject", firewallSegment, APPROVAL_ID)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"bad\"}"))) {
                int status;
                try {
                    status = mvc.perform(req.header(HttpHeaders.AUTHORIZATION, reviewer))
                            .andReturn().getResponse().getStatus();
                } catch (org.springframework.security.web.firewall.RequestRejectedException rejected) {
                    status = 400;
                }
                org.assertj.core.api.Assertions.assertThat(status).isEqualTo(400);
            }
        }

        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
        verify(ROUTING, never()).listAmendmentApprovals(any());
        verify(ROUTING, never()).approveAmendment(any(), any(), any());
        verify(ROUTING, never()).rejectAmendment(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-1002: unknown JSON fields (tier, approverId) on amendment approve/reject return HTTP 400 while valid payloads succeed")
    void unknownJsonFieldsOnAmendmentDecisionsReturn400WhileValidPayloadsSucceed() throws Exception {
        String reviewer = TestTokens.user("vp-1", "SalesVP").tenant(TENANT_A).bearer();
        String reviewerActor = TestTokens.oidOf("vp-1");
        when(ROUTING.approveAmendment(APPROVAL_ID, "ok", reviewerActor)).thenReturn(AmendmentRoutingView.builder()
                .id(APPROVAL_ID).quoteId(String.valueOf(QUOTE_ID)).approvalType("CONTRACT_MODIFICATION")
                .status("APPROVED").approvalTier("SALES_VP").approverId(reviewerActor).build());
        when(ROUTING.approveAmendment(APPROVAL_ID, null, reviewerActor)).thenReturn(AmendmentRoutingView.builder()
                .id(APPROVAL_ID).quoteId(String.valueOf(QUOTE_ID)).approvalType("CONTRACT_MODIFICATION")
                .status("APPROVED").approvalTier("SALES_VP").approverId(reviewerActor).build());
        when(ROUTING.rejectAmendment(APPROVAL_ID, "no", "details", reviewerActor)).thenReturn(AmendmentRoutingView.builder()
                .id(APPROVAL_ID).quoteId(String.valueOf(QUOTE_ID)).approvalType("CONTRACT_MODIFICATION")
                .status("REJECTED").approvalTier("SALES_VP").approverId(reviewerActor).build());

        for (String unknownBody : List.of(
                "{\"comment\":\"ok\",\"tier\":\"DEAL_DESK\"}",
                "{\"reason\":\"no\",\"approverId\":\"user-9\"}")) {
            mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", QUOTE_ID, APPROVAL_ID)
                            .header(HttpHeaders.AUTHORIZATION, reviewer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(unknownBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("UNKNOWN_REQUEST_FIELD"));

            mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject", QUOTE_ID, APPROVAL_ID)
                            .header(HttpHeaders.AUTHORIZATION, reviewer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(unknownBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("UNKNOWN_REQUEST_FIELD"));
        }

        verify(ROUTING, never()).approveAmendment(any(), any(), any());
        verify(ROUTING, never()).rejectAmendment(any(), any(), any(), any());

        mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", QUOTE_ID, APPROVAL_ID)
                        .header(HttpHeaders.AUTHORIZATION, reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve", QUOTE_ID, APPROVAL_ID)
                        .header(HttpHeaders.AUTHORIZATION, reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        mvc.perform(post("/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject", QUOTE_ID, APPROVAL_ID)
                        .header(HttpHeaders.AUTHORIZATION, reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"no\",\"comment\":\"details\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
    }
}
