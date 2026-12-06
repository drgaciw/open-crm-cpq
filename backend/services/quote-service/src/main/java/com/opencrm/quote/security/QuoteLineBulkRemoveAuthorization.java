package com.opencrm.quote.security;

import com.opencrm.quote.lifecycle.LifecycleAuthority;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * Who may write quote lines, mark a quote primary, or preview and author continuations (DRG-962 widened this from bulk remove alone).
 *
 * <p>Continuation preview and authoring (POST {@code /api/v1/quotes/continuations} and {@code /preview}) take the same
 * set (DRG-989). Line add, update, group, single delete, and mark-primary take the same set as bulk remove. The closed set that already guards a commercial
 * quote write is {@link LifecycleAuthority#ALLOWED}: {@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, and
 * {@code CFO}. {@code Admin} is not in that set. A missing or unknown role is not in it either, so the matcher
 * fails closed. The baseline chain still returns 401 when there is no token.
 */
@Configuration
public class QuoteLineBulkRemoveAuthorization {

    @Bean
    OpenCrmSecurityCustomizer quoteLineBulkRemoveEditors() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/quotes/*/line-items/bulk-remove",
                        "/api/v1/quotes/*/line-items", "/api/v1/quotes/*/line-items/group",
                        "/api/v1/quotes/*/primary")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new))
                .requestMatchers(HttpMethod.POST, "/api/v1/quotes/continuations", "/api/v1/quotes/continuations/preview")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new))
                .requestMatchers(HttpMethod.PUT, "/api/v1/quotes/*/line-items/*")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new))
                .requestMatchers(HttpMethod.DELETE, "/api/v1/quotes/*/line-items/*")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new));
    }
}
