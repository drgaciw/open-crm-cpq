package com.opencrm.configuration.product;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * DRG-982: answers "does this product belong to the caller's tenant" by reading the product from product-service
 * ({@code GET /api/v1/products/{id}}) with the caller's relayed token. product-service scopes that read to the
 * token's tenant and answers 404 for a product in another tenant, so a hidden product and an unknown one look the
 * same here. The tenant is never sent by this service; it comes only from the token product-service sees.
 * Any other failure refuses the request (fail closed).
 */
@Component
public class ProductOwnershipClient {

    private final RestClient productServiceRestClient;

    public ProductOwnershipClient(@Qualifier("productServiceRestClient") RestClient productServiceRestClient) {
        this.productServiceRestClient = productServiceRestClient;
    }

    /** @throws ResourceNotFoundException when the caller's tenant cannot see the product (404) */
    public void requireVisibleToCaller(String productId) {
        long id;
        try {
            id = Long.parseLong(productId.trim());
        } catch (NumberFormatException e) {
            throw new ResourceNotFoundException("Product", productId);
        }
        try {
            productServiceRestClient.get()
                    .uri("/api/v1/products/{id}", id)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResourceNotFoundException("Product", productId);
        } catch (ResourceAccessException e) {
            throw new BusinessException(
                    "Product service unavailable while checking the product",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRODUCT_SERVICE_UNAVAILABLE");
        } catch (RestClientException e) {
            throw new BusinessException(
                    "Could not verify the product for this tenant",
                    HttpStatus.BAD_GATEWAY,
                    "PRODUCT_OWNERSHIP_CHECK_FAILED");
        }
    }
}
