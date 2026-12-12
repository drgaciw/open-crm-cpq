package com.opencrm.approval.amendment;

import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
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

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-560 RS256 MockMvc RBAC tests for {@code /api/v1/amendment-approvals/**} with {@code ApprovalSubmitters}.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentApprovalSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.approvals.submitters.client-ids=quote-submitter",
        "opencrm.approvals.deciders.client-ids=quote-decider"
})
@DisplayName("DRG-560 / DRG-1036 /api/v1/amendment-approvals RS256 RBAC, ApprovalSubmitters & ApprovalDeciders tests")
class AmendmentApprovalSecurityTest {

    private static final String BASE = AmendmentApprovalController.PATH;
    private static final String EVALUATE_BODY = """
            {
              "quoteId": "Q-500",
              "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
              "actingUserId": "oid-seller",
              "overrideTriggered": true
            }
            """;
    private static final String SUPERSEDE_BODY = """
            {
              "quoteId": "Q-500",
              "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
              "newRevisionRef": "rev-2"
            }
            """;

    private static final AmendmentApprovalService SERVICE = mock(AmendmentApprovalService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, AmendmentApprovalController.class})
    @ComponentScan(basePackages = "com.opencrm.approval", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        AmendmentApprovalService amendmentApprovalService() {
            return SERVICE;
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
        reset(SERVICE);
        when(SERVICE.evaluateAndSubmit(any())).thenReturn(new EvaluateAndSubmitResponse(
                true, "APR-10", 10L, "SALES_VP", ApprovalStatus.PENDING, List.of("OVERRIDE"), 0));
        when(SERVICE.supersedePendingOnRevision(any(AmendmentApprovalDtos.SupersedePendingRequest.class)))
                .thenReturn(new SupersedePendingResponse("Q-500", "rev-2", 1, List.of(10L)));
        when(SERVICE.listByQuoteId(any())).thenReturn(List.of());
        when(SERVICE.approve(any(), any(), any())).thenReturn(new AmendmentApprovalView(
                10L, "APR-10", "Q-500", TestTokens.TENANT, null, ApprovalType.CONTRACT_MODIFICATION,
                ApprovalStatus.APPROVED, "SALES_VP", "OVERRIDE", "1", "USD",
                "oid-seller", "oid-vp", "Override", "OK", null, null,
                Instant.now(), Instant.now(), null, null));
        when(SERVICE.reject(any(), any(), any(), any())).thenReturn(new AmendmentApprovalView(
                10L, "APR-10", "Q-500", TestTokens.TENANT, null, ApprovalType.CONTRACT_MODIFICATION,
                ApprovalStatus.REJECTED, "SALES_VP", "OVERRIDE", "1", "USD",
                "oid-seller", "oid-vp", "Override", "No", "No", null,
                Instant.now(), null, Instant.now(), null));
    }

    @Test
    @DisplayName("anonymous receives 401 and roleless receives 403 across all amendment-approval routes")
    void anonymous401AndRoleless403() throws Exception {
        mvc.perform(post(BASE + "/evaluate-and-submit").contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/quote/Q-500")).andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("bob").bearer();
        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/supersede-pending").header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(SUPERSEDE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("evaluate-and-submit and supersede-pending admit ONLY allowlisted ApprovalSubmitters service (not decider-only service)")
    void submitAndSupersedeAreAllowlistedServiceOnly() throws Exception {
        String allowlistedSubmitter = TestTokens.service("quote-submitter", "Internal.Invoke").bearer();
        String deciderOnlyService = TestTokens.service("quote-decider", "Internal.Invoke").bearer();
        String unallowlisted = TestTokens.service("pricing-service", "Internal.Invoke").bearer();
        String user = TestTokens.user("alice", "DealDesk").bearer();

        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalRef").value("APR-10"));
        mvc.perform(post(BASE + "/supersede-pending").header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                        .contentType(MediaType.APPLICATION_JSON).content(SUPERSEDE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supersededCount").value(1));

        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, deciderOnlyService)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/supersede-pending").header(HttpHeaders.AUTHORIZATION, deciderOnlyService)
                        .contentType(MediaType.APPLICATION_JSON).content(SUPERSEDE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, unallowlisted)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, user)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/supersede-pending").header(HttpHeaders.AUTHORIZATION, user)
                        .contentType(MediaType.APPLICATION_JSON).content(SUPERSEDE_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("DRG-1036: decide and quote-list admit ONLY allowlisted ApprovalDeciders service; submitter-only service and persons are refused")
    void decisionsAndListAreBffOnly() throws Exception {
        String deciderBff = TestTokens.service("quote-decider", "Internal.Invoke").bearer();
        String submitterOnly = TestTokens.service("quote-submitter", "Internal.Invoke").bearer();
        String otherService = TestTokens.service("pricing-service", "Internal.Invoke").bearer();

        mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, deciderBff))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/10/reject?reason=bad").header(HttpHeaders.AUTHORIZATION, deciderBff))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, deciderBff))
                .andExpect(status().isOk());

        // Submitter allowlist alone CANNOT call approve, reject, or quote-get!
        mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, submitterOnly))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/10/reject?reason=bad").header(HttpHeaders.AUTHORIZATION, submitterOnly))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, submitterOnly))
                .andExpect(status().isForbidden());

        for (String tier : new String[]{"DealDesk", "SalesVP", "CFO", "CPQ.User", "Admin"}) {
            String bearer = TestTokens.user("decider-" + tier, tier).bearer();
            mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/10/reject?reason=bad").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, otherService))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, otherService))
                .andExpect(status().isForbidden());

        // Catch-all denyAll refuses DELETE even for CFO and Admin
        mvc.perform(delete(BASE + "/10").header(HttpHeaders.AUTHORIZATION, TestTokens.user("c", "CFO").bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(delete(BASE).header(HttpHeaders.AUTHORIZATION, TestTokens.user("a", "Admin").bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("DRG-1035: malformed quoteIds on evaluate, supersede, and quote list return 400 INVALID_AMENDMENT_APPROVAL_REQUEST without invoking service")
    void malformedQuoteIdsReturn400BeforeService() throws Exception {
        String allowlistedSubmitter = TestTokens.service("quote-submitter", "Internal.Invoke").bearer();
        String deciderBff = TestTokens.service("quote-decider", "Internal.Invoke").bearer();

        for (String badQuoteId : List.of("../123", "123;drop", "quote with spaces", "A".repeat(65))) {
            String evalBody = """
                    {
                      "quoteId": "%s",
                      "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
                      "actingUserId": "oid-seller"
                    }
                    """.formatted(badQuoteId);
            mvc.perform(post(BASE + "/evaluate-and-submit")
                            .header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(evalBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(AmendmentApprovalService.INVALID_AMENDMENT_APPROVAL_REQUEST));

            String supersedeBody = """
                    {
                      "quoteId": "%s",
                      "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
                      "newRevisionRef": "rev-2"
                    }
                    """.formatted(badQuoteId);
            mvc.perform(post(BASE + "/supersede-pending")
                            .header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(supersedeBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(AmendmentApprovalService.INVALID_AMENDMENT_APPROVAL_REQUEST));
        }

        for (String badPathQuoteId : List.of("quote with spaces", "bad.quote", "A".repeat(65))) {
            mvc.perform(get(BASE + "/quote/{quoteId}", badPathQuoteId)
                            .header(HttpHeaders.AUTHORIZATION, deciderBff))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(AmendmentApprovalService.INVALID_AMENDMENT_APPROVAL_REQUEST));
        }

        verify(SERVICE, never()).evaluateAndSubmit(any());
        verify(SERVICE, never()).supersedePendingOnRevision(any(AmendmentApprovalDtos.SupersedePendingRequest.class));
        verify(SERVICE, never()).listByQuoteId(any());
    }

    @Test
    @DisplayName("DRG-1002: unknown JSON fields (tier, approverId, unknownField) return 400 across all amendment endpoints while known legacy fields stay 200")
    void unknownJsonFieldsReturn400WhileLegacyKnownFieldsPass() throws Exception {
        String allowlistedSubmitter = TestTokens.service("quote-submitter", "Internal.Invoke").bearer();
        String deciderBff = TestTokens.service("quote-decider", "Internal.Invoke").bearer();

        // Known legacy fields on EvaluateAndSubmitRequest still deserialize cleanly as 200
        String legacyKnownBody = """
                {
                  "quoteId": "Q-500",
                  "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
                  "actingUserId": "oid-seller",
                  "quoteVersion": "2",
                  "currencyCode": "USD",
                  "overrideTriggered": true,
                  "backdatingTriggered": false,
                  "arrDelta": 5000,
                  "financeThresholdAmount": 1000,
                  "arrDeltaCheckRequested": true,
                  "reason": "Legacy payload"
                }
                """;
        mvc.perform(post(BASE + "/evaluate-and-submit")
                        .header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyKnownBody))
                .andExpect(status().isOk());
        reset(SERVICE);

        // Unknown fields on evaluate-and-submit -> 400
        for (String extra : List.of("\"tier\":\"CFO\"", "\"approverId\":\"mallory\"", "\"unknownField\":true")) {
            String body = """
                    {
                      "quoteId": "Q-500",
                      "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
                      "actingUserId": "oid-seller",
                      %s
                    }
                    """.formatted(extra);
            mvc.perform(post(BASE + "/evaluate-and-submit")
                            .header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }

        // Unknown fields on supersede-pending -> 400
        mvc.perform(post(BASE + "/supersede-pending")
                        .header(HttpHeaders.AUTHORIZATION, allowlistedSubmitter)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "quoteId": "Q-500",
                                  "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
                                  "newRevisionRef": "rev-2",
                                  "tier": "CFO"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Unknown fields on approve & reject DecisionRequest -> 400
        mvc.perform(post(BASE + "/10/approve")
                        .header(HttpHeaders.AUTHORIZATION, deciderBff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"ok\",\"approverId\":\"mallory\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/10/reject")
                        .header(HttpHeaders.AUTHORIZATION, deciderBff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"bad\",\"tier\":\"DEAL_DESK\"}"))
                .andExpect(status().isBadRequest());

        verify(SERVICE, never()).evaluateAndSubmit(any());
        verify(SERVICE, never()).supersedePendingOnRevision(any(AmendmentApprovalDtos.SupersedePendingRequest.class));
        verify(SERVICE, never()).approve(any(), any(), any());
        verify(SERVICE, never()).reject(any(), any(), any(), any());
    }
}
