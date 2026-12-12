package com.opencrm.quote.approval;

import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1006: the deal-desk decide endpoints of the amendment-approval BFF, end to end inside quote-service.
 * Real RS256 security chain, real {@link AmendmentApprovalBff}, real {@link ApprovalRoutingClient} talking to a
 * {@link MockRestServiceServer} that stands in for approval-routing. Proves that the approver forwarded downstream is
 * the verified token's {@code oid} (never a body field), that the role and tier checks run before any decision is
 * sent, and that approval-routing's own refusals (self-approval, superseded row) reach the browser unchanged.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentApprovalDecisionHttpTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("DRG-1006: amendment approval decide endpoints through the BFF")
class AmendmentApprovalDecisionHttpTest {

    private static final String TENANT = "33333333-3333-4333-8333-333333333333";
    private static final Long QUOTE_ID = 41L;
    private static final Long APPROVAL_ID = 501L;
    private static final String ROUTING = "http://routing.test";
    private static final String LIST_URL = ROUTING + "/api/v1/amendment-approvals/quote/" + QUOTE_ID;
    private static final String APPROVE = "/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve";
    private static final String REJECT = "/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject";

    private static final QuoteRepository QUOTES = Mockito.mock(QuoteRepository.class);
    private static final RestClient.Builder SUBMIT_BUILDER = RestClient.builder().baseUrl(ROUTING);
    private static final MockRestServiceServer ROUTING_SERVER = MockRestServiceServer.bindTo(SUBMIT_BUILDER).build();

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, AmendmentApprovalBffController.class})
    static class App {
        @Bean
        AmendmentApprovalBff amendmentApprovalBff() {
            CurrentActor actor = new CurrentActor("service:quote-service", false);
            // The relay client is never used by the amendment BFF: any call on it fails the test.
            ApprovalRoutingClient client = new ApprovalRoutingClient(
                    RestClient.builder().baseUrl("http://relay.not-used").build(), SUBMIT_BUILDER.build(), actor);
            return new AmendmentApprovalBff(QUOTES, client, actor);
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
        Mockito.reset(QUOTES);
        ROUTING_SERVER.reset();
        Quote quote = Quote.builder().quoteNumber("Q-AMEND-41").tenantId(TENANT).customerExternalId("acct-41").build();
        quote.setId(QUOTE_ID);
        when(QUOTES.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, TENANT)).thenReturn(Optional.of(quote));
    }

    @AfterEach
    void verifyRouting() {
        ROUTING_SERVER.verify();
        // A decision on an amendment approval never writes the quote (no flip to APPROVED or DRAFT).
        verify(QUOTES, never()).save(any());
    }

    private static String user(String name, String... roles) {
        return TestTokens.user(name, roles).tenant(TENANT).bearer();
    }

    private static String row(String tier, String status, String requester) {
        return "{\"id\":" + APPROVAL_ID + ",\"quoteId\":\"" + QUOTE_ID + "\",\"approvalType\":\"CONTRACT_MODIFICATION\","
                + "\"status\":\"" + status + "\",\"approvalTier\":\"" + tier + "\",\"requesterId\":\"" + requester + "\"}";
    }

    private static void expectList(String tier) {
        ROUTING_SERVER.expect(requestTo(LIST_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"data\":[" + row(tier, "PENDING", TestTokens.oidOf("seller"))
                        + "]}", MediaType.APPLICATION_JSON));
    }

    private static MockHttpServletRequestBuilder decide(String template, Object approvalId, String bearer, String body) {
        MockHttpServletRequestBuilder request = post(template, QUOTE_ID, approvalId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return bearer == null ? request : request.header(HttpHeaders.AUTHORIZATION, bearer);
    }

    @Test
    @DisplayName("DealDesk approves a DEAL_DESK row: forwarded with the token's oid as actingUserId")
    void dealDeskApproveIsForwardedWithVerifiedIdentity() throws Exception {
        String desk = TestTokens.oidOf("desk");
        expectList("DEAL_DESK");
        ROUTING_SERVER.expect(requestTo(ROUTING + "/api/v1/amendment-approvals/" + APPROVAL_ID
                        + "/approve?actingUserId=" + desk))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"comment\":\"within guardrails\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":" + APPROVAL_ID + ",\"quoteId\":\""
                        + QUOTE_ID + "\",\"approvalType\":\"CONTRACT_MODIFICATION\",\"status\":\"APPROVED\","
                        + "\"approvalTier\":\"DEAL_DESK\",\"approverId\":\"" + desk + "\"}}", MediaType.APPLICATION_JSON));

        mvc.perform(decide(APPROVE, APPROVAL_ID, user("desk", "DealDesk"),
                        "{\"comment\":\"within guardrails\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(APPROVAL_ID))
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.approverId").value(desk));
    }

    @Test
    @DisplayName("DRG-1002: unknown JSON field approverId returns HTTP 400 UNKNOWN_REQUEST_FIELD and never calls approval-routing")
    void unknownApproverIdFieldReturns400AndNeverCallsRouting() throws Exception {
        mvc.perform(decide(APPROVE, APPROVAL_ID, user("desk", "DealDesk"),
                        "{\"comment\":\"within guardrails\",\"approverId\":\"someone-else\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("UNKNOWN_REQUEST_FIELD"));
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("SalesVP rejects a SALES_VP row: reason and comment go in the body, approver from the token")
    void salesVpRejectIsForwarded() throws Exception {
        String vp = TestTokens.oidOf("vp");
        expectList("SALES_VP");
        ROUTING_SERVER.expect(requestTo(ROUTING + "/api/v1/amendment-approvals/" + APPROVAL_ID
                        + "/reject?actingUserId=" + vp))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"reason\":\"margin\",\"comment\":\"revise discount\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":" + APPROVAL_ID + ",\"quoteId\":\""
                        + QUOTE_ID + "\",\"approvalType\":\"CONTRACT_MODIFICATION\",\"status\":\"REJECTED\","
                        + "\"approvalTier\":\"SALES_VP\",\"approverId\":\"" + vp + "\"}}", MediaType.APPLICATION_JSON));

        mvc.perform(decide(REJECT, APPROVAL_ID, user("vp", "SalesVP"),
                        "{\"reason\":\"margin\",\"comment\":\"revise discount\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.approverId").value(vp));
    }

    @Test
    @DisplayName("no token is 401 on approve and reject, and nothing is looked up or sent")
    void unauthenticatedIs401() throws Exception {
        mvc.perform(decide(APPROVE, APPROVAL_ID, null, "{\"comment\":\"ok\"}")).andExpect(status().isUnauthorized());
        mvc.perform(decide(REJECT, APPROVAL_ID, null, "{\"reason\":\"no\"}")).andExpect(status().isUnauthorized());
        mvc.perform(decide(APPROVE, APPROVAL_ID, TestTokens.user("desk", "DealDesk").tenant(TENANT)
                        .signedByForeignKey().bearer(), "{\"comment\":\"ok\"}"))
                .andExpect(status().isUnauthorized());
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("a token without a review role (seller, admin, none) is 403 in the chain on approve and reject")
    void wrongRoleIs403() throws Exception {
        for (String bearer : new String[]{user("seller", "CPQ.User"), user("admin", "Admin"), user("nobody"),
                TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT).bearer()}) {
            mvc.perform(decide(APPROVE, APPROVAL_ID, bearer, "{\"comment\":\"ok\"}")).andExpect(status().isForbidden());
            mvc.perform(decide(REJECT, APPROVAL_ID, bearer, "{\"reason\":\"no\"}")).andExpect(status().isForbidden());
        }
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("a DealDesk user on a SALES_VP row is 403 INSUFFICIENT_APPROVAL_TIER and no decision is sent")
    void tierBelowRowIs403() throws Exception {
        expectList("SALES_VP");
        mvc.perform(decide(APPROVE, APPROVAL_ID, user("desk", "DealDesk"), "{\"comment\":\"ok\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_APPROVAL_TIER"));
    }

    @Test
    @DisplayName("a service token holding a review role cannot decide: 403 ACTOR_REQUIRED, no decision sent")
    void serviceTokenCannotDecide() throws Exception {
        expectList("DEAL_DESK");
        mvc.perform(decide(APPROVE, APPROVAL_ID,
                        TestTokens.service("some-agent", "DealDesk").tenant(TENANT).bearer(), "{\"comment\":\"ok\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACTOR_REQUIRED"));
    }

    @Test
    @DisplayName("approval-routing's 403 SELF_APPROVAL_FORBIDDEN reaches the browser as 403 with the same code")
    void selfApprovalSurfacesAs403() throws Exception {
        String desk = TestTokens.oidOf("desk");
        ROUTING_SERVER.expect(requestTo(LIST_URL))
                .andRespond(withSuccess("{\"success\":true,\"data\":[" + row("DEAL_DESK", "PENDING", desk) + "]}",
                        MediaType.APPLICATION_JSON));
        ROUTING_SERVER.expect(requestTo(ROUTING + "/api/v1/amendment-approvals/" + APPROVAL_ID
                        + "/approve?actingUserId=" + desk))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"message\":\"The requester cannot decide their own amendment\","
                                + "\"errorCode\":\"SELF_APPROVAL_FORBIDDEN\"}"));

        mvc.perform(decide(APPROVE, APPROVAL_ID, user("desk", "DealDesk"), "{\"comment\":\"mine\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SELF_APPROVAL_FORBIDDEN"));
    }

    @Test
    @DisplayName("an approval id that is not on this quote is 404 and no decision is sent")
    void unknownApprovalIdIs404() throws Exception {
        // MockRestServiceServer takes no expectations after the first request: register both list calls up front.
        expectList("DEAL_DESK");
        expectList("DEAL_DESK");
        mvc.perform(decide(APPROVE, 999_999L, user("desk", "DealDesk"), "{\"comment\":\"ok\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(decide(REJECT, 999_999L, user("desk", "DealDesk"), "{\"reason\":\"no\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("a row approval-routing no longer lets anyone decide (superseded) stays a 409, not a 502")
    void supersededRowConflictPassesThrough() throws Exception {
        String desk = TestTokens.oidOf("desk");
        expectList("DEAL_DESK");
        ROUTING_SERVER.expect(requestTo(ROUTING + "/api/v1/amendment-approvals/" + APPROVAL_ID
                        + "/reject?actingUserId=" + desk))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"message\":\"Can only reject PENDING amendment approval requests\","
                                + "\"errorCode\":\"INVALID_STATE_TRANSITION\"}"));

        mvc.perform(decide(REJECT, APPROVAL_ID, user("desk", "DealDesk"), "{\"reason\":\"stale\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    @DisplayName("a non-positive approval id is 400 INVALID_AMENDMENT_APPROVAL_REQUEST before any DB or routing call")
    void nonPositiveApprovalIdIs400() throws Exception {
        for (long bad : new long[]{0L, -1L, Long.MIN_VALUE}) {
            mvc.perform(decide(APPROVE, bad, user("desk", "DealDesk"), "{\"comment\":\"ok\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"));
            mvc.perform(decide(REJECT, bad, user("desk", "DealDesk"), "{\"reason\":\"no\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"));
        }
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("reject without a reason is 400 naming the body field 'reason', and nothing is sent")
    void rejectWithoutReasonNamesTheBodyField() throws Exception {
        mvc.perform(decide(REJECT, APPROVAL_ID, user("desk", "DealDesk"), "{\"comment\":\"no reason\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_AMENDMENT_APPROVAL_REQUEST"))
                .andExpect(jsonPath("$.message").value("reason is required"));
    }

    @Test
    @DisplayName("any other path under a quote's amendment-approvals is 403 for every role (deny by default)")
    void unmappedSiblingsAreDenied() throws Exception {
        String[] paths = {"/api/v1/quotes/41/amendment-approvals/501", "/api/v1/quotes/41/amendment-approvals/501/other",
                "/api/v1/quotes/41/amendment-approvals/501/approve/extra", "/api/v1/quotes/41/amendment-approvals/approve"};
        for (String path : paths) {
            for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
                mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, user("bob", role))
                                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                        .andExpect(status().isForbidden());
            }
        }
        verify(QUOTES, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
    }

    @Test
    @DisplayName("route inventory: the BFF exposes exactly list, approve and reject under amendment-approvals")
    void routeInventory() {
        RequestMappingHandlerMapping mapping = context.getBean(RequestMappingHandlerMapping.class);
        Set<String> routes = new TreeSet<>();
        mapping.getHandlerMethods().forEach((info, handler) -> {
            Set<String> patterns = info.getPathPatternsCondition() == null ? Set.of()
                    : info.getPathPatternsCondition().getPatternValues();
            for (String pattern : patterns) {
                if (pattern.contains("amendment-approvals")) {
                    for (RequestMethod verb : info.getMethodsCondition().getMethods()) {
                        routes.add(verb + " " + pattern);
                    }
                }
            }
        });
        assertThat(routes).containsExactlyInAnyOrder(
                "GET /api/v1/quotes/{quoteId}/amendment-approvals",
                "POST /api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve",
                "POST /api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject");
    }
}
