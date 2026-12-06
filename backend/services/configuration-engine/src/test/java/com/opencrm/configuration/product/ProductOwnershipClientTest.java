package com.opencrm.configuration.product;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.opencrm.security.client.OutboundAuth;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.time.Instant;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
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

    @ParameterizedTest(name = "product-service {0} fails closed as 502")
    @EnumSource(value = HttpStatus.class,
            names = {"UNAUTHORIZED", "FORBIDDEN", "INTERNAL_SERVER_ERROR", "SERVICE_UNAVAILABLE"})
    @DisplayName("product-service errors fail closed")
    void upstreamErrorsFailClosed(HttpStatus upstream) {
        server.expect(requestTo("http://product.test/api/v1/products/10"))
                .andRespond(withStatus(upstream));

        assertThatThrownBy(() -> client.requireVisibleToCaller("10"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getErrorCode()).isEqualTo("PRODUCT_OWNERSHIP_CHECK_FAILED");
                });
    }

    @Test
    @DisplayName("the caller's bearer token reaches product-service through the relay interceptor")
    void callersTokenIsRelayed() {
        Jwt jwt = Jwt.withTokenValue("caller-token").header("alg", "RS256").subject("alice")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_CPQ_USER")));
        try {
            RestClient.Builder builder = RestClient.builder().baseUrl("http://product.test")
                    .requestInterceptor(OutboundAuth.withoutServiceIdentity().relayUserToken());
            MockRestServiceServer relayed = MockRestServiceServer.bindTo(builder).build();
            relayed.expect(requestTo("http://product.test/api/v1/products/10"))
                    .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer caller-token"))
                    .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));

            new ProductOwnershipClient(builder.build()).requireVisibleToCaller("10");

            relayed.verify();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest(name = "an unfollowed {0} is not a pass: 502 for product and bundle")
    @EnumSource(value = HttpStatus.class, names = {"FOUND", "SEE_OTHER", "NOT_MODIFIED", "TEMPORARY_REDIRECT"})
    @DisplayName("any non-2xx other than 404 fails closed, including a redirect that was not followed")
    void nonSuccessWithoutErrorStatusFailsClosed(HttpStatus upstream) {
        server.expect(requestTo("http://product.test/api/v1/products/10")).andRespond(withStatus(upstream));
        server.expect(requestTo("http://product.test/api/v1/product-bundles/7")).andRespond(withStatus(upstream));

        for (Runnable check : new Runnable[] {
                () -> client.requireVisibleToCaller("10"), () -> client.requireBundleVisibleToCaller("7")}) {
            assertThatThrownBy(check::run).isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                assertThat(e.getErrorCode()).isEqualTo("PRODUCT_OWNERSHIP_CHECK_FAILED");
            });
        }
        server.verify();
    }

    @Test
    @DisplayName("DRG-984: a bundle the caller can read passes")
    void ownedBundlePasses() {
        server.expect(requestTo("http://product.test/api/v1/product-bundles/7"))
                .andRespond(withSuccess("{\"success\":true,\"data\":{\"id\":7}}", MediaType.APPLICATION_JSON));

        assertThatCode(() -> client.requireBundleVisibleToCaller("7")).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    @DisplayName("DRG-984: a bundle product-service hides is a 404; a non-numeric id is a 404 without a call")
    void hiddenBundleIsNotFound() {
        server.expect(requestTo("http://product.test/api/v1/product-bundles/7"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.requireBundleVisibleToCaller("7"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> client.requireBundleVisibleToCaller("abc"))
                .isInstanceOf(ResourceNotFoundException.class);
        server.verify();
    }

    @ParameterizedTest(name = "bundle read: product-service {0} fails closed as 502")
    @EnumSource(value = HttpStatus.class,
            names = {"UNAUTHORIZED", "FORBIDDEN", "INTERNAL_SERVER_ERROR", "SERVICE_UNAVAILABLE"})
    @DisplayName("DRG-984: bundle check errors fail closed")
    void bundleUpstreamErrorsFailClosed(HttpStatus upstream) {
        server.expect(requestTo("http://product.test/api/v1/product-bundles/7"))
                .andRespond(withStatus(upstream));

        assertThatThrownBy(() -> client.requireBundleVisibleToCaller("7"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getErrorCode()).isEqualTo("PRODUCT_OWNERSHIP_CHECK_FAILED");
                });
    }

    @Test
    @DisplayName("DRG-984: product-service unreachable on a bundle check is a 503")
    void bundleUnreachableIs503() {
        server.expect(requestTo("http://product.test/api/v1/product-bundles/7"))
                .andRespond(withException(new IOException("down")));

        assertThatThrownBy(() -> client.requireBundleVisibleToCaller("7"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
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
