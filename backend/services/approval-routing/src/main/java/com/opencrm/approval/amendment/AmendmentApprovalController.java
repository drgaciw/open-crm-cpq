package com.opencrm.approval.amendment;

import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.DecisionRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DRG-560 REST API for amendment commercial approvals and revision supersession.
 *
 * <p>Mounted strictly on {@code /api/v1/amendment-approvals} so existing {@code /api/v1/approvals/**}
 * routes and security inventories remain untouched. RBAC is enforced by
 * {@link AmendmentApprovalSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(AmendmentApprovalController.PATH)
@RequiredArgsConstructor
@Tag(name = "Amendment Approvals", description = "DRG-560 OQ17 amendment commercial approval and revision supersession")
public class AmendmentApprovalController {

    public static final String PATH = "/api/v1/amendment-approvals";

    private final AmendmentApprovalService service;

    @PostMapping("/evaluate-and-submit")
    @Operation(summary = "Evaluate OQ17 triggers and submit CONTRACT_MODIFICATION approval if required")
    public ApiResponse<EvaluateAndSubmitResponse> evaluateAndSubmit(
            @Valid @RequestBody EvaluateAndSubmitRequest request) {
        return ApiResponse.success(service.evaluateAndSubmit(request), "Amendment approval evaluated");
    }

    @PostMapping("/supersede-pending")
    @Operation(summary = "Supersede open PENDING CONTRACT_MODIFICATION approvals on amendment revision")
    public ApiResponse<SupersedePendingResponse> supersedePending(
            @Valid @RequestBody SupersedePendingRequest request) {
        return ApiResponse.success(service.supersedePendingOnRevision(request), "Pending amendment approvals superseded");
    }

    @GetMapping("/quote/{quoteId}")
    @Operation(summary = "List CONTRACT_MODIFICATION amendment approvals for a quote")
    public ApiResponse<List<AmendmentApprovalView>> listByQuoteId(@PathVariable String quoteId) {
        return ApiResponse.success(service.listByQuoteId(quoteId));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve a PENDING CONTRACT_MODIFICATION amendment approval")
    public ApiResponse<AmendmentApprovalView> approve(
            @PathVariable Long id,
            @RequestParam(required = false) String comment,
            @RequestParam(required = false) String actingUserId,
            @RequestBody(required = false) DecisionRequest body) {
        String effectiveComment = comment != null ? comment : (body == null ? null : body.comment());
        return ApiResponse.success(service.approve(id, effectiveComment, actingUserId), "Amendment approval granted");
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject a PENDING CONTRACT_MODIFICATION amendment approval")
    public ApiResponse<AmendmentApprovalView> reject(
            @PathVariable Long id,
            @RequestParam(required = false) String reason,
            @RequestParam(required = false) String comment,
            @RequestParam(required = false) String actingUserId,
            @RequestBody(required = false) DecisionRequest body) {
        String effectiveReason = reason != null ? reason : (body == null ? null : body.reason());
        String effectiveComment = comment != null ? comment : (body == null ? null : body.comment());
        return ApiResponse.success(
                service.reject(id, effectiveReason, effectiveComment, actingUserId),
                "Amendment approval rejected");
    }
}
