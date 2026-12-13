package com.opencrm.pricing.pooling;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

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
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth)
                || !auth.isAuthenticated() || auth.getAuthorities().stream().noneMatch(a ->
                EntraRoleAuthorities.authorityFor("Internal.Invoke").equals(a.getAuthority()))) throw forbidden();
        var token = auth.getToken();
        String client = token.getClaimAsString("azp");
        if (client == null || client.isBlank()) client = token.getClaimAsString("appid");
        if (!SecurityUtils.isAppOnly(token) || token.hasClaim("scp") || token.hasClaim("scope")
                || client == null || client.isBlank() || !client.equalsIgnoreCase(properties.getQuoteClientId())) {
            throw forbidden();
        }
        String tid = token.getClaimAsString("tid");
        if (!properties.isEnabled() || tid == null || tid.isBlank()) throw PooledQuote.miss();
        return tid;
    }
}
