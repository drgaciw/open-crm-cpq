package com.opencrm.quote.client;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("ApprovalRoutingClient")
class ApprovalRoutingClientTest {

    private MockRestServiceServer server;
    private ApprovalRoutingClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://routing.test");
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient.Builder submitBuilder = RestClient.builder().baseUrl("http://routing.test");
        submitServer = MockRestServiceServer.bindTo(submitBuilder).build();
        client = new ApprovalRoutingClient(builder.build(), submitBuilder.build(),
                new CurrentActor("service:quote-service", false));
        alice = TestCallers.signInUserInTenant("alice", "tenant-1", "acct-1", "CPQ.User");
    }

    @AfterEach
    void verifyServer() {
        TestCallers.clear();
        server.verify();
        submitServer.verify();
    }

    /** Submits go through the submit client (quote-service's own token), everything else through the relay client. */
    private MockRestServiceServer submitServer;
    private String alice;

    @Test
    @DisplayName("DRG-980: submit and matrix submit use the service-token client and name the signed-in person")
    void submitsNameTheActingUser() {
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals"))
                .andExpect(content().json("{\"quoteId\":\"42\",\"actingUserId\":\"" + alice
                        + "\",\"quoteTenantId\":\"tenant-1\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":1,\"quoteId\":\"42\"}}",
                        MediaType.APPLICATION_JSON));
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals/matrix-submissions"))
                .andExpect(content().json("{\"quoteId\":\"42\",\"actingUserId\":\"" + alice + "\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":[]}", MediaType.APPLICATION_JSON));

        client.submit(RoutingApprovalSubmitRequest.builder().quoteId("42").tier("CFO").build());
        client.submitMatrix(RoutingMatrixSubmitRequest.builder().quoteId("42").build());
    }

    @Test
    @DisplayName("DRG-980: a submit without a signed-in person is refused before any call")
    void submitWithoutAPersonIsRefused() {
        TestCallers.signInService("quote-service");
        assertThatThrownBy(() -> client.submit(RoutingApprovalSubmitRequest.builder().quoteId("42").tier("CFO").build()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo("ACTOR_REQUIRED"));
        assertThatThrownBy(() -> client.submitMatrix(RoutingMatrixSubmitRequest.builder().quoteId("42").build()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo("ACTOR_REQUIRED"));
        TestCallers.clear();
        assertThatThrownBy(() -> client.submit(RoutingApprovalSubmitRequest.builder().quoteId("42").tier("CFO").build()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }


    @Test
    @DisplayName("DRG-960 AC-4: a 404 from approval-routing on evaluate, submit, matrix submit and inbox stays a 404, not a 502")
    void notFoundFromRoutingIsPassedThrough() {
        server.expect(requestTo("http://routing.test/api/v1/commercial-policies/evaluate"))
                .andRespond(withResourceNotFound());
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals"))
                .andRespond(withResourceNotFound());
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals/matrix-submissions"))
                .andRespond(withResourceNotFound());

        assertThatThrownBy(() -> client.evaluateQuote(QuotePolicyEvaluationRequest.builder().quoteId("7").build()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.submit(RoutingApprovalSubmitRequest.builder().quoteId("7").tier("CFO").build()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.submitMatrix(RoutingMatrixSubmitRequest.builder().quoteId("7").build()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("DRG-960 AC-4: a 404 from approval-routing on history, inbox and policy exception stays a 404")
    void notFoundFromRoutingOnReadsAndExceptionsIsPassedThrough() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/7/history"))
                .andRespond(withResourceNotFound());
        server.expect(requestTo("http://routing.test/api/v1/approvals/inbox"))
                .andRespond(withResourceNotFound());
        server.expect(requestTo("http://routing.test/api/v1/policy-exceptions"))
                .andRespond(withResourceNotFound());

        assertThatThrownBy(() -> client.getApprovalHistory(7L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.listInbox(null)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.recordPolicyException(RoutingRecordPolicyExceptionRequest.builder()
                .quoteId("7").build())).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void quoteHistoryUsesScopedEndpointAndRetainsDecisions() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"success":true,"data":[
                          {"id":1,"quoteId":"42","status":"PENDING","approvalTier":"DEAL_DESK"},
                          {"id":2,"quoteId":"42","status":"APPROVED","approvalTier":"DEAL_DESK"},
                          {"id":3,"quoteId":"42","status":"REJECTED","approvalTier":"CFO"}]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(client.getByQuoteId(42L)).extracting(routingApproval -> routingApproval.getStatus())
                .containsExactly("PENDING", "APPROVED", "REJECTED");
    }

    @Test
    void quoteHistoryTreatsMissingEndpointAsUpstreamFailure() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/42"))
                .andRespond(withResourceNotFound());
        assertThatThrownBy(() -> client.getByQuoteId(42L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("APPROVAL_ROUTING_HISTORY_FAILED");
    }

    @Test
    void quoteHistoryRejectsUnsuccessfulEnvelope() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/42"))
                .andRespond(withSuccess("""
                        {"success":false,"message":"Unavailable"}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.getByQuoteId(42L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("APPROVAL_ROUTING_HISTORY_FAILED");
    }

    @Test
    void quoteHistoryAcceptsEmptyData() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/42"))
                .andRespond(withSuccess("""
                        {"success":true,"data":[]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(client.getByQuoteId(42L)).isEmpty();
    }

    @Test
    @DisplayName("submit POSTs to /api/v1/approvals and parses PENDING")
    void submitParsesCreated() {
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"quoteId":"42","tier":"DEAL_DESK","reason":"Quote approval submitted via BFF",
                         "actingUserId":"%s","quoteTenantId":"tenant-1"}
                        """.formatted(alice), JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "message": "Approval request created",
                          "data": {
                            "id": 9001,
                            "uuid": "u-1",
                            "quoteId": "42",
                            "status": "PENDING",
                            "approvalTier": "DEAL_DESK",
                            "requesterId": "agent"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        RoutingApprovalDto dto = client.submit(RoutingApprovalSubmitRequest.builder()
                .quoteId("42")
                .tier("DEAL_DESK")
                .reason("Quote approval submitted via BFF")
                .build());

        assertThat(dto.getId()).isEqualTo(9001L);
        assertThat(dto.getQuoteId()).isEqualTo("42");
        assertThat(dto.getStatus()).isEqualTo("PENDING");
        assertThat(dto.getApprovalTier()).isEqualTo("DEAL_DESK");
    }

    @Test
    void submitIncludesRampBindingWhenPresent() {
        String fingerprint = "a".repeat(64);
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"quoteId":"42","tier":"SALES_VP","reason":"Ramp governance",
                         "pricingFingerprint":"%s","governingPeriod":2,"actingUserId":"%s",
                         "quoteTenantId":"tenant-1"}
                        """.formatted(fingerprint, alice), JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"id":9002,"quoteId":"42","status":"PENDING",
                         "approvalTier":"SALES_VP","pricingFingerprint":"%s","governingPeriod":2}}
                        """.formatted(fingerprint), MediaType.APPLICATION_JSON));
        RoutingApprovalDto dto = client.submit(RoutingApprovalSubmitRequest.builder()
                .quoteId("42").tier("SALES_VP").reason("Ramp governance")
                .pricingFingerprint(fingerprint).governingPeriod(2).build());
        assertThat(dto.getPricingFingerprint()).isEqualTo(fingerprint);
        assertThat(dto.getGoverningPeriod()).isEqualTo(2);
    }

    @Test
    @DisplayName("getPending parses list payload")
    void getPendingParsesList() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/pending"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": [
                            {"id": 1, "quoteId": "7", "status": "PENDING", "approvalTier": "CFO"}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        List<RoutingApprovalDto> pending = client.getPending();
        assertThat(pending).hasSize(1);
        assertThat(pending.getFirst().getApprovalTier()).isEqualTo("CFO");
    }

    @Test
    @DisplayName("getById maps 404 to ResourceNotFoundException")
    void getByIdNotFound() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/55"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withResourceNotFound());

        assertThatThrownBy(() -> client.getById(55L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("approve maps transport/API failure to BusinessException")
    void approveMapsEmptyBody() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/9/approve"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"success": false, "message": "boom"}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.approve(9L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("APPROVAL_ROUTING_APPROVE_FAILED");
    }

    @Test
    @DisplayName("ADR-016 step 4: approval-routing's 403 reaches the caller as 403 with its code, not a 502")
    void refusalsPassThrough() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/9/reject?reason=too%20steep"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body("""
                        {"success":false,"message":"Deciding a CFO approval needs one of the roles [ROLE_CFO]",
                         "errorCode":"APPROVER_ROLE_REQUIRED"}
                        """));

        assertThatThrownBy(() -> client.reject(9L, "too steep"))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(refused.getErrorCode()).isEqualTo("APPROVER_ROLE_REQUIRED");
                    assertThat(refused.getMessage()).contains("ROLE_CFO");
                });
    }

    @Test
    @DisplayName("ADR-016 step 4: approve and reject send no approver; approval-routing takes it from the token")
    void decisionsSendNoIdentity() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/9/approve"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"id":9,"quoteId":"42","status":"APPROVED","approverId":"oid-1"}}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.approve(9L).getApproverId()).isEqualTo("oid-1");
    }

    @Test
    @DisplayName("approve forwards the quote version the BFF stamped")
    void approveSendsQuoteVersion() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/9/approve?comment=ship%20it&quoteVersion=5"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"id":9,"quoteId":"42","status":"APPROVED"}}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.approve(9L, "ship it", 5L).getStatus()).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("GetApprovalHistory calls the quote timeline")
    void approvalHistoryUsesTheTimelineEndpoint() {
        server.expect(requestTo("http://routing.test/api/v1/approvals/quote/42/history"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"success":true,"data":[
                          {"id":1,"approvalId":7,"quoteId":"42","kind":"ESCALATED","eventName":"ApprovalEscalated","quoteVersion":2},
                          {"id":2,"approvalId":7,"quoteId":"42","kind":"COMMENT","commentId":100,"quoteVersion":4,"body":"try 12 percent"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.getApprovalHistory(42L)).extracting(routingApprovalHistoryEntry -> routingApprovalHistoryEntry.getKind())
                .containsExactly("ESCALATED", "COMMENT");
    }
    @Test
    void keyedSubmissionSendsKeyAsHeaderNotPayload() {
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("Idempotency-Key", "quote-submit:42:v7"))
                .andExpect(content().json("{\"quoteId\":\"42\",\"tier\":\"DEAL_DESK\",\"reason\":null,\"actingUserId\":\"" + alice + "\",\"quoteTenantId\":\"tenant-1\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":9001,\"quoteId\":\"42\",\"status\":\"PENDING\"}}", MediaType.APPLICATION_JSON));
        assertThat(client.submit(RoutingApprovalSubmitRequest.builder().quoteId("42").tier("DEAL_DESK")
                .idempotencyKey("quote-submit:42:v7").build()).getId()).isEqualTo(9001L);
    }

    @Test
    @DisplayName("DRG-1006: amendment list, approve, and reject call approval-routing via the service-token submit client")
    void amendmentCallsUseServiceTokenClient() {
        submitServer.expect(requestTo("http://routing.test/api/v1/amendment-approvals/quote/7"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"success":true,"data":[{"id":9,"quoteId":"7","approvalType":"CONTRACT_MODIFICATION",
                         "status":"PENDING","approvalTier":"SALES_VP"}]}
                        """, MediaType.APPLICATION_JSON));
        submitServer.expect(requestTo("http://routing.test/api/v1/amendment-approvals/9/approve?actingUserId=vp-oid"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"comment\":\"approved\",\"reason\":null}", JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"id":9,"quoteId":"7","approvalType":"CONTRACT_MODIFICATION",
                         "status":"APPROVED","approvalTier":"SALES_VP","approverId":"vp-oid"}}
                        """, MediaType.APPLICATION_JSON));
        submitServer.expect(requestTo("http://routing.test/api/v1/amendment-approvals/9/reject?actingUserId=vp-oid"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"comment\":\"needs revision\",\"reason\":\"margin\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"id":9,"quoteId":"7","approvalType":"CONTRACT_MODIFICATION",
                         "status":"REJECTED","approvalTier":"SALES_VP","approverId":"vp-oid"}}
                        """, MediaType.APPLICATION_JSON));

        List<AmendmentRoutingView> listed = client.listAmendmentApprovals("7");
        AmendmentRoutingView approved = client.approveAmendment(9L, "approved", "vp-oid");
        AmendmentRoutingView rejected = client.rejectAmendment(9L, "margin", "needs revision", "vp-oid");

        assertThat(listed).extracting(amendmentRoutingView -> amendmentRoutingView.getId()).containsExactly(9L);
        assertThat(approved.getStatus()).isEqualTo("APPROVED");
        assertThat(rejected.getStatus()).isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("DRG-1009: submitMatrix serializes server-derived quoteAccountId onto /api/v1/approvals/matrix-submissions")
    void submitMatrixSerializesQuoteAccountId() {
        submitServer.expect(requestTo("http://routing.test/api/v1/approvals/matrix-submissions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"quoteId\":\"42\",\"quoteTenantId\":\"tenant-1\","
                        + "\"quoteAccountId\":\"acct-42\",\"actingUserId\":\"" + alice + "\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":[]}", MediaType.APPLICATION_JSON));

        client.submitMatrix(RoutingMatrixSubmitRequest.builder()
                .quoteId("42")
                .quoteTenantId("tenant-1")
                .quoteAccountId("acct-42")
                .build());
    }

    @Test
    @DisplayName("DRG-1035: listAmendmentApprovals rejects malformed/traversal quoteIds with 400 before HTTP call")
    void listAmendmentApprovalsRejectsMalformedQuoteId() {
        for (String bad : new String[]{"", " ", "../123", "123;drop", "quote with space", "1".repeat(65)}) {
            assertThatThrownBy(() -> client.listAmendmentApprovals(bad))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_AMENDMENT_APPROVAL_REQUEST");
                    });
        }
    }

    @Test
    @DisplayName("DRG-560 H2: evaluate-and-submit uses the service-token client and names the signed-in person")
    void evaluateAndSubmitAmendmentNamesTheActingUser() {
        submitServer.expect(requestTo("http://routing.test/api/v1/amendment-approvals/evaluate-and-submit"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"quoteId\":\"cq-abc\",\"actingUserId\":\"" + alice
                        + "\",\"quoteTenantId\":\"tenant-1\"}"))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"approvalRequired\":true,"
                        + "\"approvalRef\":\"APR-42\",\"approvalId\":42,\"approvalTier\":\"DEAL_DESK\","
                        + "\"status\":\"PENDING\",\"breachTypes\":[\"BACKDATING\"],\"supersededCount\":0}}",
                        MediaType.APPLICATION_JSON));

        AmendmentEvaluateAndSubmitResponse result = client.evaluateAndSubmitAmendment(
                AmendmentEvaluateAndSubmitRequest.builder().quoteId("cq-abc").currencyCode("USD").build());

        assertThat(result.getApprovalRef()).isEqualTo("APR-42");
        assertThat(result.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(result.isApprovalRequired()).isTrue();
    }

    @Test
    @DisplayName("DRG-560 H2: evaluate-and-submit maps 503 to SERVICE_UNAVAILABLE")
    void evaluateAndSubmitAmendmentFailsClosedOn503() {
        submitServer.expect(requestTo("http://routing.test/api/v1/amendment-approvals/evaluate-and-submit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.evaluateAndSubmitAmendment(
                AmendmentEvaluateAndSubmitRequest.builder().quoteId("cq-abc").build()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_ROUTING_UNAVAILABLE");
                });
    }
}
