package com.opencrm.contract.security;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * CAM-local chain-level 403 refusal audit listener for the Admin/Ops S4 document apply route
 * ({@code POST /api/v1/contracts/amendments/{amendmentId}:apply}, DRG-582 / DRG-628).
 *
 * <p>Consumes Spring Security's {@link AuthorizationDeniedEvent} published by the shared baseline
 * HTTP authorization filter without modifying {@code libs/security} or introducing any custom filter
 * chain. Ignores unauthenticated/anonymous denials (which translate to HTTP 401) and appends one
 * BC-20 {@link AuditTrailService} entry for authenticated non-Admin 403 refusals when an
 * {@link AuditTrailService} bean is available.
 */
@Component
public class DocumentApplyAdminRefusalAuditListener {

    public static final String AGGREGATE_TYPE = "AmendmentDocument";
    public static final String ACTION_APPLY_REFUSED = "APPLY_REFUSED";
    public static final String REASON_ROLE_FORBIDDEN = "ROLE_FORBIDDEN";

    private static final int MAX_AGGREGATE_ID_LENGTH = 100;
    private static final int MAX_PRINCIPAL_LENGTH = 255;
    private static final Pattern ADMIN_APPLY_PATH =
            Pattern.compile("^/api/v1/contracts/amendments/([^/]+):apply$");

    private final ObjectProvider<AuditTrailService> auditTrailService;

    public DocumentApplyAdminRefusalAuditListener(ObjectProvider<AuditTrailService> auditTrailService) {
        this.auditTrailService = auditTrailService;
    }

    @EventListener
    public void onAuthorizationDenied(AuthorizationDeniedEvent<?> event) {
        if (event == null || !(event.getObject() instanceof HttpServletRequest request)) {
            return;
        }
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return;
        }
        String path = relativePath(request);
        if (path == null) {
            return;
        }
        Matcher matcher = ADMIN_APPLY_PATH.matcher(path);
        if (!matcher.matches()) {
            return;
        }
        Authentication authentication = resolveAuthentication(event.getAuthentication());
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return;
        }

        String amendmentId = cap(matcher.group(1), MAX_AGGREGATE_ID_LENGTH);
        String tenantId = verifiedTenantId(authentication);
        String principal = principalOrNull(authentication);
        String authorities = sortedAuthorities(authentication);
        String correlationId = CorrelationIdFilter.resolvedId(request);
        String details = "reason=" + REASON_ROLE_FORBIDDEN
                + ";authorities=" + authorities
                + ";correlationId=" + (correlationId != null ? correlationId : "NONE")
                + ";path=" + path;
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

        auditTrailService.ifAvailable(audit -> audit.append(new AppendAuditEntryCommand(
                tenantId,
                AGGREGATE_TYPE,
                amendmentId,
                principal,
                ACTION_APPLY_REFUSED,
                details,
                occurredAt)));
    }

    private static Authentication resolveAuthentication(Supplier<Authentication> supplier) {
        return supplier != null ? supplier.get() : null;
    }

    private static String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return null;
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private static String verifiedTenantId(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwt) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                try {
                    return UUID.fromString(tid.trim()).toString();
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String principalOrNull(Authentication authentication) {
        String name = authentication.getName();
        if (name == null || name.isBlank()) {
            return null;
        }
        return cap(name.trim(), MAX_PRINCIPAL_LENGTH);
    }

    private static String sortedAuthorities(Authentication authentication) {
        Collection<? extends GrantedAuthority> authorities = authentication.getAuthorities();
        if (authorities == null || authorities.isEmpty()) {
            return "NONE";
        }
        String joined = authorities.stream()
                .map(grantedAuthority -> grantedAuthority.getAuthority())
                .filter(authority -> authority != null && !authority.isBlank())
                .sorted()
                .collect(Collectors.joining(" "));
        return joined.isEmpty() ? "NONE" : joined;
    }

    private static String cap(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
