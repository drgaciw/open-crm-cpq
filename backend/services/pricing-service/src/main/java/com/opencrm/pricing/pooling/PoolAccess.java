package com.opencrm.pricing.pooling;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;

/** Never upgrade a relayed user token or an arbitrary Internal.Invoke app to the quote authority. */
public final class PoolAccess {
    private PoolAccess() {}

    public static void rejectPublic(PricingContext context) {
        if (context != null && context.getLineItems() != null && context.getLineItems().stream()
                .anyMatch(line -> line != null && line.getPool() != null)) throw forbidden();
    }

    public static BusinessException forbidden() {
        return new BusinessException("Pooling requires quote-service", HttpStatus.FORBIDDEN, "POOL_FORBIDDEN");
    }

    static String tenant(PoolingProperties properties) {
        return quoteAppTenant(properties).orElseThrow(PoolAccess::forbidden);
    }

    /**
     * Quote-service snapshot pricing, or a Deal Desk person repricing a server-owned allocation
     * manifest. Public execute/simulate still {@link #rejectPublic(PricingContext)}; the pooled-quote
     * HTTP path still uses {@link #tenant(PoolingProperties)}.
     */
    static String pricingTenant(PoolingProperties properties) {
        return quoteAppTenant(properties).or(() -> dealDeskTenant(properties)).orElseThrow(PoolAccess::forbidden);
    }

    private static Optional<String> quoteAppTenant(PoolingProperties properties) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth)
                || !auth.isAuthenticated() || auth.getAuthorities().stream().noneMatch(a ->
                EntraRoleAuthorities.authorityFor("Internal.Invoke").equals(a.getAuthority()))) {
            return Optional.empty();
        }
        var token = auth.getToken();
        String client = token.getClaimAsString("azp");
        if (client == null || client.isBlank()) client = token.getClaimAsString("appid");
        if (!SecurityUtils.isAppOnly(token) || token.hasClaim("scp") || token.hasClaim("scope")
                || client == null || client.isBlank() || !client.equalsIgnoreCase(properties.getQuoteClientId())) {
            return Optional.empty();
        }
        String tid = token.getClaimAsString("tid");
        if (!properties.isEnabled() || tid == null || tid.isBlank()) throw PooledQuote.miss();
        return Optional.of(tid);
    }

    private static Optional<String> dealDeskTenant(PoolingProperties properties) {
        return SecurityUtils.getCurrentUser()
                .filter(user -> user.hasRole(EntraRoleAuthorities.authorityFor("DealDesk")))
                .map(user -> {
                    String tid = user.getTenantId();
                    if (!properties.isEnabled() || tid == null || tid.isBlank()) throw PooledQuote.miss();
                    return tid;
                });
    }
}
