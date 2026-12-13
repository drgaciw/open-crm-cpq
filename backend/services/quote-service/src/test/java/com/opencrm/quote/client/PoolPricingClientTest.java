package com.opencrm.quote.client;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.quote.config.RestClientConfig;
import com.opencrm.security.client.OutboundAuth;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PoolPricingClientTest {
    @Test void usesServiceCredentialAndPreservesEvidenceAndUniformMiss() {
        var auth = new OutboundAuth(() -> Optional.of("quote-app"), false);
        var builder = new RestClientConfig().poolPricingRestClient("http://pricing.test", auth).mutate();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new PoolPricingClient(builder.build());
        var start = LocalDate.of(2026, 1, 1);
        var body = new PooledQuote("A", "Q", "AC", "NA", "USD", start, 12, "v1", null, "NEW",
                List.of(new PooledQuote.Line("1", "A", 60, "SEAT", null, null, null, start, start.plusMonths(1))));
        String url = "http://pricing.test/internal/v1/pricing/pooled-quotes";
        server.expect(requestTo(url)).andExpect(header("Authorization", "Bearer quote-app"))
                .andExpect(jsonPath("$.lines[0].billingUnit").value("SEAT"))
                .andExpect(jsonPath("$.lines[0].unitPrice").doesNotExist())
                .andRespond(withSuccess("""
                        {"success":true,"data":{"success":true,"lineResults":[{"pool":{"lineId":"1"},"contractedPrice":{}}]}}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withResourceNotFound());
        assertThat(client.price(body).getLineResults().getFirst().getPool().path("lineId").asText()).isEqualTo("1");
        assertThatThrownBy(() -> client.price(body)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getStatus().value()).isEqualTo(404));
        server.verify();
    }
}
