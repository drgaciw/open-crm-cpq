package com.opencrm.product.catalog;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.SecurityUtils;
import org.springframework.http.HttpStatus;

import java.util.Objects;
import java.util.Optional;

/**
 * Entra {@code tid} of the current user token, the same deliberately weak per-deployment interim quote-service
 * uses for {@code quotes.tenant_id} (DRG-632). Service tokens and requests with no verified caller (including
 * {@code dev} mode, which has no principal) have none and resolve to null. A person's token with a missing or blank
 * claim is refused with 403 (DRG-995). Never read from a request body.
 *
 * <p>ADR-036 ("account-tenant ownership") is Proposed, not accepted, and authorizes no verified per-customer
 * tenant; this resolver does not claim to supply one.
 */
public final class ProductTenantResolver {

    private ProductTenantResolver() {
    }

    /**
     * DRG-995: a person's token without a tenant is refused (403) instead of reading the rows that have none. The role
     * check of the security chain has already run by the time this is called. Callers that are not people (app-only
     * service tokens, requests with no verified caller) have no tenant and keep resolving to null.
     */
    public static String currentTenantId() {
        return SecurityUtils.getCurrentUser()
                .map(user -> requireTenant(user.getTenantId()))
                .orElse(null);
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("A tenant is required for this request", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId.strip();
    }

    /**
     * DRG-970: the product's tenant must equal the caller's; a null tenant matches only a null-tenant caller.
     * An unknown, deleted or foreign id is the same {@link ResourceNotFoundException}, so a 404 never says which.
     */
    public static Product requireOwned(ProductRepository repository, Long id, String label) {
        return findOwned(repository, id).orElseThrow(() -> new ResourceNotFoundException(label, id));
    }

    public static Optional<Product> findOwned(ProductRepository repository, Long id) {
        String tenantId = currentTenantId();
        return repository.findByIdAndDeletedFalse(id).filter(product -> Objects.equals(product.getTenantId(), tenantId));
    }
}
