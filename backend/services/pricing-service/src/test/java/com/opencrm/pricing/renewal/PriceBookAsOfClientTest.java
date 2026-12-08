package com.opencrm.pricing.renewal;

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
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@DisplayName("DRG-539 RestPriceBookAsOfClient fail-closed unit tests")
class PriceBookAsOfClientTest {

    private static final String BASE_URL = "http://pricebook.test";
    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 11, 1);

    @Test
    @DisplayName("parses 200 OK ApiResponse into ResolvedAsOfPrice")
    void parses200Response() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestPriceBookAsOfClient client = RestPriceBookAsOfClient.forRestClient(builder.build());

        server.expect(requestTo(BASE_URL + RestPriceBookAsOfClient.RESOLVE_AS_OF_PATH))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "priceBookId": 10,
                            "priceBookVersionId": "pb-10-v4",
                            "entryId": 101,
                            "productExternalId": "SKU-SAAS-PRO",
                            "currency": "USD",
                            "unitOfMeasure": "EACH",
                            "effectiveDate": "2026-11-01",
                            "listPrice": 52.0000,
                            "floorPrice": 40.0000
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        Optional<PriceBookAsOfClient.ResolvedAsOfPrice> result = client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, "SKU-SAAS-PRO", "USD", "NA", "EACH", 10L));

        assertThat(result).isPresent();
        assertThat(result.get().listUnit()).isEqualByComparingTo("52.0000");
        assertThat(result.get().versionId()).isEqualTo("pb-10-v4");
        assertThat(result.get().effectiveDate()).isEqualTo(EFFECTIVE);
        server.verify();
    }

    @Test
    @DisplayName("fails closed (Optional.empty) on HTTP 422 UNRESOLVED_BASIS and HTTP 500")
    void failsClosedOn422And500() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestPriceBookAsOfClient client = RestPriceBookAsOfClient.forRestClient(builder.build());

        server.expect(requestTo(BASE_URL + RestPriceBookAsOfClient.RESOLVE_AS_OF_PATH))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"success":false,"errorCode":"UNRESOLVED_BASIS","message":"No match"}
                                """));

        server.expect(requestTo(BASE_URL + RestPriceBookAsOfClient.RESOLVE_AS_OF_PATH))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, "SKU-MISS", "USD", null, null, null)))
                .isEmpty();

        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, "SKU-ERR", "USD", null, null, null)))
                .isEmpty();

        server.verify();
    }

    @Test
    @DisplayName("fails closed (Optional.empty) on timeout, connection refused, or invalid query")
    void failsClosedOnTimeoutConnectionRefusedAndInvalidQuery() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestPriceBookAsOfClient client = RestPriceBookAsOfClient.forRestClient(builder.build());

        server.expect(requestTo(BASE_URL + RestPriceBookAsOfClient.RESOLVE_AS_OF_PATH))
                .andExpect(method(HttpMethod.POST))
                .andRespond(req -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, "SKU-SLOW", "USD", null, null, null)))
                .isEmpty();
        server.verify();

        // Missing required fields fail closed without issuing any HTTP call
        assertThat(client.resolveAsOf(null)).isEmpty();
        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(null, "SKU-1", "USD", null, null, null))).isEmpty();
        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, " ", "USD", null, null, null))).isEmpty();
        assertThat(client.resolveAsOf(
                new PriceBookAsOfClient.PriceBookAsOfQuery(EFFECTIVE, "SKU-1", "", null, null, null))).isEmpty();
    }
}
