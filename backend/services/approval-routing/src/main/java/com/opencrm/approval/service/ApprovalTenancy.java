package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Entra {@code tid} of the current token. The same interim tenant key quote-service stores on {@code Quote.tenantId}.
 * A missing claim is null. Never read from a request body.
 */
public final class ApprovalTenancy {

    private ApprovalTenancy() {
    }

    public static String currentTenantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            return null;
        }
        String tenantId = jwt.getToken().getClaimAsString("tid");
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        return tenantId.strip();
    }

    /**
     * A different tenant, a row with no tenant (so an unbackfilled row is not shared), and a different account when
     * the caller is account-scoped all answer 404, exactly like a missing id (H4, user decision 2026-11-24). A token
     * without {@code tid} is refused. Dev mode, with no token, returns without checking.
     */
    public static void requireSameTenant(ApprovalRequest request) {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant()) {
            throw new com.opencrm.common.exception.BusinessException("Tenant is not on the verified token",
                    org.springframework.http.HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (!scope.enforced()) {
            return;
        }
        String owner = request.getTenantId() == null ? null : request.getTenantId().strip();
        if (owner == null || owner.isEmpty() || !owner.equals(scope.tenantId())) {
            throw new ResourceNotFoundException("ApprovalRequest", request.getId());
        }
        if (scope.accountId() != null && !scope.accountId().equals(request.getAccountId())) {
            throw new ResourceNotFoundException("ApprovalRequest", request.getId());
        }
    }
}
