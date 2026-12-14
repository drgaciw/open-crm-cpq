package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Explicit ADR-016 checks. DealDesk drafts and submits, CFO approves, Admin publishes. The three humans must be
 * different people. Service principals are never authors.
 */
@Component
final class ManagedPolicyAuth {

    // Managed approvals bind to a verified Entra object ID, never an actor alias or subject fallback.
    private static final Pattern OBJECT_ID = Pattern.compile(
            "[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");

    static final String AUTHOR_ROLE = "DealDesk";
    static final String APPROVER_ROLE = "CFO";
    static final String PUBLISHER_ROLE = "Admin";

    record Actor(String tenantId, String id, boolean dealDesk, boolean cfo, boolean admin) {
    }

    Optional<String> tenant() {
        JwtAuthenticationToken jwt = jwtOrNull();
        if (jwt == null) {
            return Optional.empty();
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(tid.trim());
    }

    Optional<Actor> human() {
        try {
            return Optional.of(requireHuman());
        } catch (BusinessException ex) {
            return Optional.empty();
        }
    }

    Actor requireDealDesk() {
        Actor actor = requireHuman();
        if (!actor.dealDesk()) {
            throw roleForbidden();
        }
        return actor;
    }

    Actor requirePreview() {
        Actor actor = requireHuman();
        if (!actor.dealDesk() && !actor.cfo() && !actor.admin()) {
            throw roleForbidden();
        }
        return actor;
    }

    void requireApprover(Actor actor, String author) {
        if (!actor.cfo()) {
            throw roleForbidden();
        }
        if (author != null && actor.id().equalsIgnoreCase(author)) {
            throw distinctHuman();
        }
    }

    void requirePublisher(Actor actor, String author, String approver) {
        if (!actor.admin()) {
            throw roleForbidden();
        }
        if ((author != null && actor.id().equalsIgnoreCase(author))
                || (approver != null && actor.id().equalsIgnoreCase(approver))) {
            throw distinctHuman();
        }
    }

    void requireAuthor(Actor actor, String author) {
        if (!actor.dealDesk()) {
            throw roleForbidden();
        }
        if (author == null || !actor.id().equalsIgnoreCase(author)) {
            throw new BusinessException("Only the author can submit this revision",
                    HttpStatus.FORBIDDEN, PolicyRegistry.AUTHOR_MISMATCH);
        }
    }

    Actor requireHuman() {
        JwtAuthenticationToken jwt = jwtOrNull();
        if (jwt == null) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, PolicyRegistry.TENANT_REQUIRED);
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, PolicyRegistry.TENANT_REQUIRED);
        }
        String idtyp = jwt.getToken().getClaimAsString("idtyp");
        String scp = jwt.getToken().getClaimAsString("scp");
        String oid = jwt.getToken().getClaimAsString("oid");
        if ("app".equalsIgnoreCase(idtyp) || scp == null || scp.isBlank()
                || oid == null || !OBJECT_ID.matcher(oid.trim()).matches()) {
            throw new BusinessException("Verified human principal is required",
                    HttpStatus.FORBIDDEN, PolicyRegistry.ACTOR_REQUIRED);
        }
        return new Actor(tid.trim(), oid.trim(),
                has(jwt, AUTHOR_ROLE), has(jwt, APPROVER_ROLE), has(jwt, PUBLISHER_ROLE));
    }

    private static JwtAuthenticationToken jwtOrNull() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
            return null;
        }
        return jwt;
    }

    private static boolean has(JwtAuthenticationToken jwt, String role) {
        String authority = EntraRoleAuthorities.authorityFor(role);
        return jwt.getAuthorities().stream().anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private static BusinessException roleForbidden() {
        return new BusinessException("Role is not allowed for this action",
                HttpStatus.FORBIDDEN, PolicyRegistry.ROLE_FORBIDDEN);
    }

    private static BusinessException distinctHuman() {
        return new BusinessException("A different person must perform this action",
                HttpStatus.FORBIDDEN, PolicyRegistry.DISTINCT_HUMAN_REQUIRED);
    }
}
