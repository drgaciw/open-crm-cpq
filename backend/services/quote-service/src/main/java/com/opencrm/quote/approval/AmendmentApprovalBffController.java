package com.opencrm.quote.approval;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.quote.client.AmendmentRoutingView;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Browser entry for amendment approvals. approval-routing is not on the gateway for this path.
 */
@RestController
@RequestMapping("/api/v1/quotes/{quoteId}/amendment-approvals")
@RequiredArgsConstructor
public class AmendmentApprovalBffController {

    private final AmendmentApprovalBff bff;

    @GetMapping
    public ApiResponse<List<AmendmentRoutingView>> list(@PathVariable String quoteId) {
        return ApiResponse.success(bff.list(AmendmentApprovalBff.parseValidQuoteId(quoteId)));
    }

    @PostMapping("/{approvalId}/approve")
    public ApiResponse<AmendmentRoutingView> approve(
            @PathVariable String quoteId,
            @PathVariable Long approvalId,
            @RequestBody(required = false) AmendmentDecisionRequest body) {
        Long validQuoteId = AmendmentApprovalBff.parseValidQuoteId(quoteId);
        String comment = body == null ? null : body.comment();
        return ApiResponse.success(bff.approve(validQuoteId, approvalId, comment), "Amendment approval granted");
    }

    @PostMapping("/{approvalId}/reject")
    public ApiResponse<AmendmentRoutingView> reject(
            @PathVariable String quoteId,
            @PathVariable Long approvalId,
            @RequestBody(required = false) AmendmentDecisionRequest body) {
        Long validQuoteId = AmendmentApprovalBff.parseValidQuoteId(quoteId);
        String reason = body == null ? null : body.reason();
        String comment = body == null ? null : body.comment();
        return ApiResponse.success(bff.reject(validQuoteId, approvalId, reason, comment), "Amendment approval rejected");
    }
}
