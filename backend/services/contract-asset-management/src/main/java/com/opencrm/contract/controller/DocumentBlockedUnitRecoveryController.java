package com.opencrm.contract.controller;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.documents.apply.DocumentApplyException;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommand;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommitResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryDryRunResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryRequest;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-627 internal-only S4 blocked-unit recovery endpoints (OQ5 Option A).
 *
 * <p>{@code /internal/**} is already restricted to {@code Internal.Invoke} by the baseline security chain.
 * Not exposed on the gateway. Tenant is derived strictly from verified JWT {@code tid}; actor is derived
 * strictly from authenticated {@link Authentication#getName()} (fail-closed if blank or missing).</p>
 */
@RestController
@RequestMapping(DocumentBlockedUnitRecoveryController.BASE_PATH)
public class DocumentBlockedUnitRecoveryController {

    static final String BASE_PATH = "/internal/v1/amendments/{amendmentId}/units";
    private static final String DRY_RUN = "/{unitNo}:recovery-dry-run";
    public static final String DRY_RUN_PATH = BASE_PATH + DRY_RUN;
    private static final String RECOVER = "/{unitNo}:recover";
    public static final String RECOVER_PATH = BASE_PATH + RECOVER;

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    private final DocumentBlockedUnitRecoveryService service;

    public DocumentBlockedUnitRecoveryController(DocumentBlockedUnitRecoveryService service) {
        this.service = service;
    }

    @PostMapping(DRY_RUN)
    public ApiResponse<RecoveryDryRunResult> dryRun(
            @PathVariable UUID amendmentId,
            @PathVariable int unitNo,
            @RequestBody(required = false) RecoveryRequest body,
            HttpServletRequest request) {
        return ApiResponse.success(service.dryRun(toCommand(amendmentId, unitNo, body, request)));
    }

    @PostMapping(RECOVER)
    public ApiResponse<RecoveryCommitResult> recover(
            @PathVariable UUID amendmentId,
            @PathVariable int unitNo,
            @RequestBody(required = false) RecoveryRequest body,
            HttpServletRequest request) {
        return ApiResponse.success(service.recover(toCommand(amendmentId, unitNo, body, request)));
    }

    private static RecoveryCommand toCommand(
            UUID amendmentId,
            int unitNo,
            RecoveryRequest body,
            HttpServletRequest request) {
        if (unitNo < 1) {
            throw new BusinessException("unitNo must be a positive integer",
                    HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        String correlationId = CorrelationIdFilter.resolvedId(request);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String callerId = requireCaller(authentication);
        UUID tenantId = requireTenant(authentication);
        String authorities = authorities(authentication);

        String pin = body == null ? null : body.observedPricebookVersion();
        if (pin != null && (pin.isBlank() || pin.length() > 64)) {
            throw new BusinessException("observedPricebookVersion must be 1 to 64 characters",
                    HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        return new RecoveryCommand(amendmentId, unitNo, tenantId, callerId, authorities, correlationId, pin, pin != null);
    }

    private static UUID requireTenant(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw new DocumentApplyException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, DocumentBlockedUnitRecoveryService.TENANT_REQUIRED);
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw new DocumentApplyException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, DocumentBlockedUnitRecoveryService.TENANT_REQUIRED);
        }
        try {
            return UUID.fromString(tid.trim());
        } catch (IllegalArgumentException ex) {
            throw new DocumentApplyException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, DocumentBlockedUnitRecoveryService.TENANT_REQUIRED);
        }
    }

    private static String requireCaller(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()
                || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(authentication.getName().trim())) {
            throw new DocumentApplyException("Verified caller identity is required",
                    HttpStatus.FORBIDDEN, DocumentBlockedUnitRecoveryService.ACTOR_REQUIRED);
        }
        return authentication.getName().trim();
    }

    private static String authorities(Authentication authentication) {
        if (authentication == null) {
            return "";
        }
        return authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .sorted()
                .collect(Collectors.joining(" "));
    }
}
