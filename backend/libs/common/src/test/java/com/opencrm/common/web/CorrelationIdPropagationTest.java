package com.opencrm.common.web;

import com.opencrm.common.event.EventCorrelation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("DRG-303: outbound calls carry the current correlation id")
class CorrelationIdPropagationTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://peer.test")
            .requestInterceptor(CorrelationIdPropagation.interceptor());
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @Test
    @DisplayName("inside a correlation scope the id is sent as X-Correlation-Id")
    void sendsTheCurrentId() {
        server.expect(requestTo("http://peer.test/x"))
                .andExpect(header(CorrelationIdFilter.HEADER, "corr-9"))
                .andRespond(withSuccess());

        try (EventCorrelation.Scope ignored = EventCorrelation.begin("corr-9", null)) {
            builder.build().get().uri("/x").retrieve().toBodilessEntity();
        }
        server.verify();
    }

    @Test
    @DisplayName("outside any scope no header is added")
    void noScopeNoHeader() {
        server.expect(requestTo("http://peer.test/x"))
                .andExpect(headerDoesNotExist(CorrelationIdFilter.HEADER))
                .andRespond(withSuccess());

        builder.build().get().uri("/x").retrieve().toBodilessEntity();
        server.verify();
    }

    @Test
    @DisplayName("an id the caller set explicitly is left alone")
    void explicitHeaderWins() {
        server.expect(requestTo("http://peer.test/x"))
                .andExpect(header(CorrelationIdFilter.HEADER, "explicit"))
                .andRespond(withSuccess());

        try (EventCorrelation.Scope ignored = EventCorrelation.begin("corr-9", null)) {
            builder.build().get().uri("/x").header(CorrelationIdFilter.HEADER, "explicit").retrieve()
                    .toBodilessEntity();
        }
        server.verify();
    }
}
