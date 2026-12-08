package com.opencrm.contract.controller;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.documents.apply.ApplyCommand;
import com.opencrm.contract.documents.apply.ApplyResult;
import com.opencrm.contract.documents.apply.DocumentApplyOrchestrator;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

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

    public AmendmentAdminApplyController(DocumentApplyOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @PostMapping(PATH)
    public ApiResponse<DocumentApplyController.ApplyView> apply(
            @PathVariable UUID amendmentId,
            @RequestBody(required = false) DocumentApplyController.ApplyPins body,
            HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        UUID tenantId = requireTenant(authentication);
        String correlationId = CorrelationIdFilter.resolvedId(request);
        ApplyResult result = orchestrator.apply(new ApplyCommand(
                amendmentId,
                tenantId,
                caller(authentication),
                authorities(authentication),
                correlationId,
                pins(body)));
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

    private static UUID requireTenant(Authentication authentication) {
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
