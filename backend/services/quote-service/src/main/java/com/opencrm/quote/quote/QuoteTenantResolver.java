package com.opencrm.quote.quote;

import com.opencrm.security.SecurityUtils;

/**
 * Entra {@code tid} of the current user token. Service tokens, anonymous callers, and
 * dev-mode principals have none. A blank claim is stored as null. Never read from a request body.
 */
public final class QuoteTenantResolver {

    private QuoteTenantResolver() {
    }

    public static String currentTenantId() {
        return SecurityUtils.getCurrentUser()
                .map(userContext -> userContext.getTenantId())
                .filter(value -> !value.isBlank())
                .map(text -> text.strip())
                .orElse(null);
    }
}
