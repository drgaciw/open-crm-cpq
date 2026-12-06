package com.opencrm.configuration.product;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** DRG-982: product-service answers the tenant-ownership question (its product read is tenant-scoped, 404 otherwise). */
@DisplayName("ProductOwnershipClient")
class ProductOwnershipClientTest {

    private MockRestServiceServer server;
    private ProductOwnershipClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://product.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ProductOwnershipClient(builder.build());
    }

    @Test
    @DisplayName("a product the caller can read passes")
    void ownedProductPasses() {
        server.expect(requestTo("http://product.test/api/v1/products/10"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":10}}", MediaType.APPLICATION_JSON));

        assertThatCode(() -> client.requireVisibleToCaller("10")).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    @DisplayName("a product product-service hides (other tenant or unknown) is a 404")
    void hiddenProductIsNotFound() {
        server.expect(requestTo("http://product.test/api/v1/products/10"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.requireVisibleToCaller("10"))
                .isInstanceOf(ResourceNotFoundException.class);
        server.verify();
    }

    @Test
    @DisplayName("a non-numeric product id cannot exist in the catalog: 404 without a call")
    void nonNumericIdIsNotFound() {
        assertThatThrownBy(() -> client.requireVisibleToCaller("abc"))
                .isInstanceOf(ResourceNotFoundException.class);
        server.verify();
    }

    @Test
    @DisplayName("product-service errors fail closed")
    void upstreamErrorsFailClosed() {
        server.expect(requestTo("http://product.test/api/v1/products/10"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.requireVisibleToCaller("10")).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("product-service unreachable is a 503")
    void unreachableIs503() {
        server.expect(requestTo("http://product.test/api/v1/products/10"))
                .andRespond(withException(new IOException("down")));

        assertThatThrownBy(() -> client.requireVisibleToCaller("10"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
