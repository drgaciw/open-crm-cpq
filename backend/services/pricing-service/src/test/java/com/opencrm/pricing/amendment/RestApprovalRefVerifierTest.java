package com.opencrm.pricing.amendment;

import com.opencrm.pricing.amendment.ApprovalRefVerifier.ApprovalRefVerificationResult;
import com.opencrm.pricing.amendment.ApprovalRefVerifier.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@DisplayName("DRG-1007 RestApprovalRefVerifier fail-closed unit tests")
class RestApprovalRefVerifierTest {

    private static final String BASE_URL = "http://approval-routing.test";
    private static final String TENANT_1 = "tenant-1";

    @Test
    @DisplayName("parses all 5 pinned DEC-030 statuses from GET /api/v1/approvals/internal/verify")
    void parsesAllFivePinnedStatuses() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestApprovalRefVerifier verifier = RestApprovalRefVerifier.forRestClient(builder.build());

        // 1. VALID_APPROVED
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-42&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": true,
                            "status": "VALID_APPROVED",
                            "approvalId": 42,
                            "approvalStatus": "APPROVED",
                            "tenantId": "tenant-1"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        // 2. NOT_FOUND
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-MISSING&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": false,
                            "status": "NOT_FOUND"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        // 3. TENANT_MISMATCH
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-OTHER&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": false,
                            "status": "TENANT_MISMATCH"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        // 4. NOT_APPROVED
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-PEND&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": false,
                            "status": "NOT_APPROVED",
                            "approvalId": 55,
                            "approvalStatus": "PENDING",
                            "tenantId": "tenant-1"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        // 5. SUPERSEDED
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-OLD&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": false,
                            "status": "SUPERSEDED",
                            "approvalId": 56,
                            "approvalStatus": "SUPERSEDED",
                            "tenantId": "tenant-1"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        ApprovalRefVerificationResult valid = verifier.verify("APR-42", TENANT_1);
        assertThat(valid.isValidApproved()).isTrue();
        assertThat(valid.status()).isEqualTo(Status.VALID_APPROVED);
        assertThat(valid.approvalId()).isEqualTo(42L);
        assertThat(valid.tenantId()).isEqualTo(TENANT_1);

        assertThat(verifier.verify("APR-MISSING", TENANT_1).status()).isEqualTo(Status.NOT_FOUND);
        assertThat(verifier.verify("APR-OTHER", TENANT_1).status()).isEqualTo(Status.TENANT_MISMATCH);

        ApprovalRefVerificationResult pending = verifier.verify("APR-PEND", TENANT_1);
        assertThat(pending.valid()).isFalse();
        assertThat(pending.status()).isEqualTo(Status.NOT_APPROVED);
        assertThat(pending.approvalStatus()).isEqualTo("PENDING");

        ApprovalRefVerificationResult superseded = verifier.verify("APR-OLD", TENANT_1);
        assertThat(superseded.valid()).isFalse();
        assertThat(superseded.status()).isEqualTo(Status.SUPERSEDED);

        server.verify();
    }

    @Test
    @DisplayName("fails closed on HTTP 500, 403, timeout, unconfigured baseUrl, unknown status, and cross-tenant VALID_APPROVED")
    void failsClosedOnErrorsTimeoutUnconfiguredAndTamperedPayload() {
        // Unconfigured baseUrl fails closed without making HTTP calls
        RestApprovalRefVerifier unconfigured = new RestApprovalRefVerifier("", null);
        ApprovalRefVerificationResult uncfgRes = unconfigured.verify("APR-42", TENANT_1);
        assertThat(uncfgRes.valid()).isFalse();
        assertThat(uncfgRes.status()).isEqualTo(Status.VERIFIER_UNAVAILABLE);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestApprovalRefVerifier verifier = RestApprovalRefVerifier.forRestClient(builder.build());

        // HTTP 500 -> VERIFIER_UNAVAILABLE
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-500&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        // HTTP 403 -> VERIFIER_UNAVAILABLE
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-403&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        // Timeout -> VERIFIER_UNAVAILABLE
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-SLOW&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(req -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        // Cross-tenant VALID_APPROVED payload -> fail closed TENANT_MISMATCH
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-CROSS&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": true,
                            "status": "VALID_APPROVED",
                            "approvalId": 99,
                            "approvalStatus": "APPROVED",
                            "tenantId": "tenant-2"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        // Unknown status -> VERIFIER_UNAVAILABLE
        server.expect(requestTo(BASE_URL + "/api/v1/approvals/internal/verify?ref=APR-ODD&tenantId=tenant-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "valid": true,
                            "status": "MYSTERY_STATE",
                            "tenantId": "tenant-1"
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThat(verifier.verify("APR-500", TENANT_1).status()).isEqualTo(Status.VERIFIER_UNAVAILABLE);
        assertThat(verifier.verify("APR-403", TENANT_1).status()).isEqualTo(Status.VERIFIER_UNAVAILABLE);
        assertThat(verifier.verify("APR-SLOW", TENANT_1).status()).isEqualTo(Status.VERIFIER_UNAVAILABLE);
        assertThat(verifier.verify("APR-CROSS", TENANT_1).status()).isEqualTo(Status.TENANT_MISMATCH);
        assertThat(verifier.verify("APR-ODD", TENANT_1).status()).isEqualTo(Status.VERIFIER_UNAVAILABLE);

        server.verify();
    }
}
