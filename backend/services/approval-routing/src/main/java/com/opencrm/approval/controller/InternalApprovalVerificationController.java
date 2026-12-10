package com.opencrm.approval.controller;

import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.service.ApprovalRefVerificationService;
import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DRG-1007 internal approval reference verification endpoint.
 * Secured strictly to {@code Internal.Invoke} callers by {@code ApprovalRoutingRoleSecurityConfiguration}.
 */
@RestController
@RequestMapping("/api/v1/approvals/internal")
@RequiredArgsConstructor
@Tag(name = "Internal Approval Verification", description = "DRG-1007 service-to-service approval reference verification")
public class InternalApprovalVerificationController {

    private final ApprovalRefVerificationService verificationService;

    @GetMapping("/verify")
    @Operation(summary = "Verify an approval reference for a tenant, optionally scoped to an approval type and quote ids (Internal.Invoke only)")
    public ApiResponse<ApprovalRefVerificationDto> verify(
            @RequestParam(name = "ref", required = false) String ref,
            @RequestParam(name = "tenantId", required = false) String tenantId,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "quoteId", required = false) List<String> quoteIds) {
        return ApiResponse.success(verificationService.verify(ref, tenantId, type, quoteIds));
    }
}
