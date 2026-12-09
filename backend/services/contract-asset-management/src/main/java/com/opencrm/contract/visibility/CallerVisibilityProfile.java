package com.opencrm.contract.visibility;

import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * DRG-595 caller visibility profile derived strictly from verified JWT claims and authorities.
 * Preserves the ADR-016 5-role Entra catalog (zero new Entra roles): read-only Sales Ops and
 * Finance visibility is detected via delivered {@code sales-ops.read} / {@code finance.read}
 * tokens in JWT {@code scp} or {@code permissions} claims.
 */
public record CallerVisibilityProfile(
        String actorId,
        boolean admin,
        boolean salesOpsRead,
        boolean financeRead
) {

    public static final String CLAIM_SALES_OPS_READ = "sales-ops.read";
    public static final String CLAIM_FINANCE_READ = "finance.read";

    public boolean hasReadOnlyPermission() {
        return salesOpsRead || financeRead;
    }

    public static CallerVisibilityProfile fromAuthentication(Authentication authentication) {
        if (authentication == null) {
            return new CallerVisibilityProfile(null, false, false, false);
        }
        String adminAuthority = EntraRoleAuthorities.authorityFor("Admin");
        boolean isAdmin = false;
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            if (adminAuthority.equals(authority.getAuthority())) {
                isAdmin = true;
                break;
            }
        }

        String actorId = authentication.getName();
        Set<String> tokens = new HashSet<>();

        Object principal = authentication.getPrincipal();
        if (principal instanceof Jwt jwt) {
            String oid = jwt.getClaimAsString("oid");
            if (oid != null && !oid.isBlank()) {
                actorId = oid;
            } else if (jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
                actorId = jwt.getSubject();
            }
            collectClaimTokens(jwt.getClaim("scp"), tokens);
            collectClaimTokens(jwt.getClaim("permissions"), tokens);
        }

        return new CallerVisibilityProfile(
                actorId,
                isAdmin,
                tokens.contains(CLAIM_SALES_OPS_READ),
                tokens.contains(CLAIM_FINANCE_READ)
        );
    }

    private static void collectClaimTokens(Object raw, Set<String> out) {
        if (raw == null) {
            return;
        }
        if (raw instanceof String s) {
            for (String part : s.trim().split("[\\s,]+")) {
                if (!part.isBlank()) {
                    out.add(part.toLowerCase(Locale.ROOT));
                }
            }
        } else if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item != null) {
                    collectClaimTokens(item.toString(), out);
                }
            }
        }
    }
}
