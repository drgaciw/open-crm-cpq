package com.opencrm.quote.quote;

import com.opencrm.quote.lineitem.QuoteLineItem;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** DRG-956 fixtures: verified callers, and the quote line a subscription line was sold from. */
final class TestCallers {

    private TestCallers() {
    }

    static void user(String tid) {
        signIn(token(tid).claim("oid", "seller-1").claim("scp", "access_as_user").claim("azp", "quote-ui").build());
    }

    static void service(String tid) {
        signIn(token(tid).claim("azp", "quote-client").claim("idtyp", "app").build());
    }

    static void clear() {
        SecurityContextHolder.clearContext();
    }

    static QuoteLineItem soldLine(String customer, String tenant) {
        return QuoteLineItem.builder()
                .quote(Quote.builder().customerExternalId(customer).tenantId(tenant).build())
                .build();
    }

    private static Jwt.Builder token(String tid) {
        return Jwt.withTokenValue("t").header("alg", "none").subject("subject").claim("tid", tid);
    }

    private static void signIn(Jwt jwt) {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES));
    }
}
