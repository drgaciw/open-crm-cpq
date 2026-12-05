package com.opencrm.quote.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("PricingServiceClient.getAuditTrail for the evidence chain (DRG-312)")
class PricingServiceClientAuditTrailTest {

    private MockRestServiceServer server;
    private PricingServiceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://pricing.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new PricingServiceClient(builder.build());
    }

    @AfterEach
    void verifyServer() {
        server.verify();
    }

    @Test
    @DisplayName("binds the audit summary fields and ignores snapshots and trace bytes")
    void bindsAuditSummaries() {
        server.expect(requestTo("http://pricing.test/api/v1/pricing/audit/Q-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"success": true, "data": [{
                          "id": 11, "uuid": "u-1", "quoteExternalId": "Q-1",
                          "inputSnapshot": "{}", "outputSnapshot": "{}", "calculationTrace": "AAEC",
                          "executedAt": "2026-11-01T10:00:00Z", "configHash": "cfg-abc",
                          "priceBookVersion": "PB-1", "procedureVersion": "P-1", "traceStatus": "CAPTURED"
                        }]}
                        """, MediaType.APPLICATION_JSON));

        List<PricingAuditView> audits = client.getAuditTrail("Q-1");

        assertThat(audits).containsExactly(new PricingAuditView(11L, Instant.parse("2026-11-01T10:00:00Z"),
                "cfg-abc", "PB-1", "P-1", "CAPTURED"));
    }

    @Test
    @DisplayName("a pricing 5xx is a transport failure, not an empty list")
    void serverErrorThrows() {
        server.expect(requestTo("http://pricing.test/api/v1/pricing/audit/Q-1")).andRespond(withServerError());

        assertThatThrownBy(() -> client.getAuditTrail("Q-1")).isInstanceOf(RestClientException.class);
    }
}
