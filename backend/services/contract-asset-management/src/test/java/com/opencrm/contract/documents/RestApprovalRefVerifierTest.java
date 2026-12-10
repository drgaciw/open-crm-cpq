package com.opencrm.contract.documents;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@DisplayName("DRG-1007 CAM RestApprovalRefVerifier fail-closed unit tests")
class RestApprovalRefVerifierTest {

    private static final String BASE = "http://approval-routing.test";
    private static final String TENANT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";

    @Test
    @DisplayName("unconfigured base URL fails closed with VERIFIER_UNAVAILABLE")
    void unconfiguredBaseUrlFailsClosed() {
        RestApprovalRefVerifier verifier = new RestApprovalRefVerifier("", null);

        ApprovalRefVerifier.ApprovalRefVerificationResult result = verifier.verify("APR-42", TENANT);

        assertThat(result.isValidApproved()).isFalse();
        assertThat(result.status()).isEqualTo(ApprovalRefVerifier.Status.VERIFIER_UNAVAILABLE);
    }

    @Test
    @DisplayName("blank approvalRef returns NOT_FOUND and blank tenantId returns TENANT_MISMATCH before HTTP")
    void blankInputsFailClosedLocally() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestApprovalRefVerifier verifier = RestApprovalRefVerifier.forRestClient(builder.build());

        assertThat(verifier.verify("   ", TENANT).status()).isEqualTo(ApprovalRefVerifier.Status.NOT_FOUND);
        assertThat(verifier.verify("APR-42", " ").status()).isEqualTo(ApprovalRefVerifier.Status.TENANT_MISMATCH);
        server.verify();
    }

    @Test
    @DisplayName("VALID_APPROVED succeeds when tenant matches and approvalStatus is APPROVED")
    void validApprovedSucceeds() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestApprovalRefVerifier verifier = RestApprovalRefVerifier.forRestClient(builder.build());

        server.expect(requestTo(BASE + "/api/v1/approvals/internal/verify?ref=APR-42&tenantId=" + TENANT))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": true,
                            "status": "VALID_APPROVED",
                            "approvalId": 42,
                            "approvalStatus": "APPROVED",
                            "tenantId": "%s"
                          }
                        }
                        """.formatted(TENANT), MediaType.APPLICATION_JSON));

        ApprovalRefVerifier.ApprovalRefVerificationResult result = verifier.verify("APR-42", TENANT);

        assertThat(result.isValidApproved()).isTrue();
        assertThat(result.status()).isEqualTo(ApprovalRefVerifier.Status.VALID_APPROVED);
        assertThat(result.approvalId()).isEqualTo(42L);
        assertThat(result.tenantId()).isEqualTo(TENANT);
        server.verify();
    }

    @Test
    @DisplayName("maps NOT_FOUND, TENANT_MISMATCH, NOT_APPROVED, and SUPERSEDED wire outcomes accurately")
    void mapsAllNegativeWireOutcomes() {
        assertWireStatus("NOT_FOUND", false, null, null, null, ApprovalRefVerifier.Status.NOT_FOUND);
        assertWireStatus("TENANT_MISMATCH", false, null, null, null, ApprovalRefVerifier.Status.TENANT_MISMATCH);
        assertWireStatus("NOT_APPROVED", false, 55L, "PENDING", TENANT, ApprovalRefVerifier.Status.NOT_APPROVED);
        assertWireStatus("SUPERSEDED", false, 81L, "SUPERSEDED", TENANT, ApprovalRefVerifier.Status.SUPERSEDED);
    }

    @Test
    @DisplayName("fails closed on VALID_APPROVED tenant mismatch, valid=false, unrecognized status, and HTTP 5xx/403")
    void failsClosedOnTamperedPayloadOrHttpFailure() {
        // VALID_APPROVED returning a different tenantId -> TENANT_MISMATCH
        assertWireStatus("VALID_APPROVED", true, 42L, "APPROVED", "other-tenant",
                ApprovalRefVerifier.Status.TENANT_MISMATCH);

        // VALID_APPROVED with valid=false -> VERIFIER_UNAVAILABLE
        assertWireStatus("VALID_APPROVED", false, 42L, "APPROVED", TENANT,
                ApprovalRefVerifier.Status.VERIFIER_UNAVAILABLE);

        // Unrecognized status -> VERIFIER_UNAVAILABLE
        assertWireStatus("MYSTERY_STATE", true, 42L, "APPROVED", TENANT,
                ApprovalRefVerifier.Status.VERIFIER_UNAVAILABLE);

        // HTTP 503 -> VERIFIER_UNAVAILABLE
        RestClient.Builder builder503 = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server503 = MockRestServiceServer.bindTo(builder503).build();
        server503.expect(requestTo(BASE + "/api/v1/approvals/internal/verify?ref=APR-42&tenantId=" + TENANT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(RestApprovalRefVerifier.forRestClient(builder503.build()).verify("APR-42", TENANT).status())
                .isEqualTo(ApprovalRefVerifier.Status.VERIFIER_UNAVAILABLE);
        server503.verify();

        // HTTP 403 -> VERIFIER_UNAVAILABLE
        RestClient.Builder builder403 = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server403 = MockRestServiceServer.bindTo(builder403).build();
        server403.expect(requestTo(BASE + "/api/v1/approvals/internal/verify?ref=APR-42&tenantId=" + TENANT))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThat(RestApprovalRefVerifier.forRestClient(builder403.build()).verify("APR-42", TENANT).status())
                .isEqualTo(ApprovalRefVerifier.Status.VERIFIER_UNAVAILABLE);
        server403.verify();
    }

    @Test
    @DisplayName("scoped verify sends type and every quoteId candidate, and maps WRONG_TYPE / QUOTE_MISMATCH / VALID_APPROVED")
    void scopedVerifySendsTypeAndQuoteIdsAndMapsScopeOutcomes() {
        String quoteUuid = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee";
        java.util.List<String> quotes = java.util.List.of(quoteUuid, "101", "Q-00101");
        String url = BASE + "/api/v1/approvals/internal/verify?ref=APR-7&tenantId=" + TENANT
                + "&type=CONTRACT_MODIFICATION&quoteId=" + quoteUuid + "&quoteId=101&quoteId=Q-00101";

        for (String[] wire : new String[][]{
                {"WRONG_TYPE", "false", "WRONG_TYPE"},
                {"QUOTE_MISMATCH", "false", "QUOTE_MISMATCH"},
                {"VALID_APPROVED", "true", "VALID_APPROVED"}}) {
            RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            server.expect(requestTo(url))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess("""
                            {
                              "success": true,
                              "data": {
                                "valid": %s,
                                "status": "%s",
                                "approvalId": 7,
                                "approvalStatus": "APPROVED",
                                "tenantId": "%s"
                              }
                            }
                            """.formatted(wire[1], wire[0], TENANT), MediaType.APPLICATION_JSON));

            ApprovalRefVerifier.ApprovalRefVerificationResult result = RestApprovalRefVerifier
                    .forRestClient(builder.build())
                    .verify("APR-7", TENANT, "CONTRACT_MODIFICATION", quotes);

            assertThat(result.status()).as(wire[0]).isEqualTo(ApprovalRefVerifier.Status.valueOf(wire[2]));
            assertThat(result.isValidApproved()).as(wire[0]).isEqualTo(Boolean.parseBoolean(wire[1]));
            server.verify();
        }
    }

    private void assertWireStatus(
            String wireStatus,
            boolean valid,
            Long approvalId,
            String approvalStatus,
            String returnedTenant,
            ApprovalRefVerifier.Status expected) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestApprovalRefVerifier verifier = RestApprovalRefVerifier.forRestClient(builder.build());

        String idJson = approvalId == null ? "null" : approvalId.toString();
        String appStatusJson = approvalStatus == null ? "null" : "\"" + approvalStatus + "\"";
        String tenantJson = returnedTenant == null ? "null" : "\"" + returnedTenant + "\"";
        server.expect(requestTo(BASE + "/api/v1/approvals/internal/verify?ref=APR-99&tenantId=" + TENANT))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": %s,
                            "status": "%s",
                            "approvalId": %s,
                            "approvalStatus": %s,
                            "tenantId": %s
                          }
                        }
                        """.formatted(valid, wireStatus, idJson, appStatusJson, tenantJson), MediaType.APPLICATION_JSON));

        ApprovalRefVerifier.ApprovalRefVerificationResult result = verifier.verify("APR-99", TENANT);
        assertThat(result.isValidApproved()).isFalse();
        assertThat(result.status()).isEqualTo(expected);
        server.verify();
    }
}
