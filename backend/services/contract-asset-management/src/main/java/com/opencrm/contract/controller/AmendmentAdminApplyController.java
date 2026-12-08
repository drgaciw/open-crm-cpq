package com.opencrm.contract.controller;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.documents.apply.ApplyCommand;
import com.opencrm.contract.documents.apply.ApplyResult;
import com.opencrm.contract.documents.apply.DocumentApplyOrchestrator;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-628 role-gated Admin/Ops S4 document apply endpoint.
 *
 * <p>Secured by {@code DocumentApplyAdminSecurityConfiguration} ({@code Admin} role only).
 * Tenant is derived strictly from the verified JWT {@code tid} claim (fail-closed 403
 * {@code TENANT_REQUIRED} when missing, blank, or non-UUID; never from request headers or body).
 * Cross-tenant documents fail closed with 404 inside {@link DocumentApplyOrchestrator}.
 */
@RestController
public class AmendmentAdminApplyController {

    public static final String PATH = "/api/v1/contracts/amendments/{amendmentId}:apply";

    private final DocumentApplyOrchestrator orchestrator;
    private final ObjectProvider<AuditTrailService> auditTrailService;

    @Autowired
    public AmendmentAdminApplyController(
            DocumentApplyOrchestrator orchestrator,
            ObjectProvider<AuditTrailService> auditTrailService) {
        this.orchestrator = orchestrator;
        this.auditTrailService = auditTrailService;
    }

    public AmendmentAdminApplyController(DocumentApplyOrchestrator orchestrator) {
        this(orchestrator, null);
    }

    @PostMapping(PATH)
    public ApiResponse<DocumentApplyController.ApplyView> apply(
            @PathVariable UUID amendmentId,
            @RequestBody(required = false) DocumentApplyController.ApplyPins body,
            HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String correlationId = CorrelationIdFilter.resolvedId(request);
        String caller = caller(authentication);
        String authorities = authorities(authentication);
        UUID tenantId = requireTenant(authentication, amendmentId, caller, authorities, correlationId);
        ApplyResult result = orchestrator.apply(new ApplyCommand(
                amendmentId,
                tenantId,
                caller,
                authorities,
                correlationId,
                pins(body),
                true));
        return ApiResponse.success(new DocumentApplyController.ApplyView(
                amendmentId,
                result.status().name(),
                result.replayed(),
                unitOutcomes(result.unitOutcomes())));
    }

    private static List<DocumentApplyController.ApplyView.UnitOutcome> unitOutcomes(
            List<ApplyResult.UnitOutcome> units) {
        if (units == null) {
            return null;
        }
        return units.stream()
                .map(unit -> new DocumentApplyController.ApplyView.UnitOutcome(
                        unit.unitId(), unit.outcome(), unit.reason()))
                .toList();
    }

    private UUID requireTenant(
            Authentication authentication,
            UUID amendmentId,
            String caller,
            String authorities,
            String correlationId) {
        if (authentication instanceof JwtAuthenticationToken jwt) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                try {
                    return UUID.fromString(tid.trim());
                } catch (IllegalArgumentException ignored) {
                    // falls through to TENANT_REQUIRED
                }
            }
        }
        if (auditTrailService != null) {
            String authSummary = authorities.isBlank() ? "NONE" : authorities;
            String principal = caller.length() <= 255 ? caller : caller.substring(0, 255);
            String details = "reason=TENANT_REQUIRED;authorities=" + authSummary
                    + ";correlationId=" + correlationId
                    + ";detail=Tenant is not on the verified token";
            auditTrailService.ifAvailable(audit -> audit.append(new AppendAuditEntryCommand(
                    null,
                    "AmendmentDocument",
                    amendmentId.toString(),
                    principal,
                    DocumentApplyOrchestrator.EVENT_REFUSED,
                    details,
                    Instant.now().truncatedTo(ChronoUnit.MICROS))));
        }
        throw new BusinessException(
                "Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }

    private static String caller(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "unknown";
        }
        return authentication.getName();
    }

    private static String authorities(Authentication authentication) {
        if (authentication == null) {
            return "";
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .sorted()
                .collect(Collectors.joining(" "));
    }

    private static Map<Integer, String> pins(DocumentApplyController.ApplyPins body) {
        Map<Integer, String> pins = new LinkedHashMap<>();
        if (body == null || body.pins() == null) {
            return pins;
        }
        for (DocumentApplyController.ApplyPins.Pin pin : body.pins()) {
            if (pin == null || pin.unitNo() == null || pin.unitNo() < 1) {
                throw new BusinessException(
                        "unitNo must be a positive integer", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
            }
            if (pin.pricebookVersion() == null
                    || pin.pricebookVersion().isBlank()
                    || pin.pricebookVersion().length() > 64) {
                throw new BusinessException(
                        "pricebookVersion must be 1 to 64 characters",
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_REJECTED");
            }
            if (pins.put(pin.unitNo(), pin.pricebookVersion()) != null) {
                throw new BusinessException(
                        "duplicate pin for unit " + pin.unitNo(),
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_REJECTED");
            }
        }
        return pins;
    }
}
