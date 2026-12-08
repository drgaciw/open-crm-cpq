package com.opencrm.pricebook.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-539 authorization customizer for {@code POST /internal/v1/price-books/resolve-as-of}.
 *
 * <p>Explicitly scopes rules to {@code /internal/v1/price-books/resolve-as-of} ONLY, leaving
 * {@code /internal/v1/price-books/resolve-batch} untouched. Under ADR-016
 * ({@code OpenCrmSecurityAutoConfiguration}), {@code /internal/**} is gated by {@code Internal.Invoke}
 * ahead of service customizers; this customizer adds the route-specific authority matcher via
 * {@link OpenCrmSecurityCustomizer} on the single baseline filter chain.</p>
 */
@Configuration(proxyBeanMethods = false)
public class InternalPriceBookAsOfAuthorization {

    static final String INTERNAL_INVOKE = EntraRoleAuthorities.authorityFor("Internal.Invoke");
    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    @Bean
    OpenCrmSecurityCustomizer internalPriceBookResolveAsOfRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/internal/v1/price-books/resolve-as-of")
                .hasAnyAuthority(INTERNAL_INVOKE, ADMIN);
    }
}
