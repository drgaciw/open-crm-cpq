package com.opencrm.product.catalog;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;

import java.util.Objects;
import java.util.Optional;

/**
 * Entra {@code tid} of the current user token, the same deliberately weak per-deployment interim quote-service
 * uses for {@code quotes.tenant_id} (DRG-632). Service tokens, anonymous callers, and dev-mode principals have
 * none. A blank claim is stored as null. Never read from a request body.
 *
 * <p>ADR-036 ("account-tenant ownership") is Proposed, not accepted, and authorizes no verified per-customer
 * tenant; this resolver does not claim to supply one.
 */
public final class ProductTenantResolver {

    private ProductTenantResolver() {
    }

    public static String currentTenantId() {
        return SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(value -> !value.isBlank())
                .map(String::strip)
                .orElse(null);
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
