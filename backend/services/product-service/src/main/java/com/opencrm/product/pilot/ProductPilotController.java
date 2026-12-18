package com.opencrm.product.pilot;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.pilot.PilotDtos.GuaranteedQuoteCheckRequest;
import com.opencrm.product.pilot.PilotDtos.GuaranteedQuoteCheckResult;
import com.opencrm.product.pilot.PilotDtos.PilotLaunchRequest;
import com.opencrm.product.pilot.PilotDtos.PilotLaunchResultDto;
import com.opencrm.product.pilot.PilotDtos.ProposalDto;
import com.opencrm.product.pilot.PilotDtos.ProposalIntakeRequest;
import com.opencrm.product.pilot.PilotDtos.ScaleDecisionRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-1067 (N5.1..N5.2) REST API for product proposals, controlled pilots, and independently reviewed scaling.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/proposals")
public class ProductPilotController {

    private final ProductPilotService service;

    public ProductPilotController(ProductPilotService service) {
        this.service = service;
    }

    @PostMapping("/intake")
    public ResponseEntity<ApiResponse<ProposalDto>> submitIntake(@RequestBody ProposalIntakeRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.submitIntake(request), "Proposal recorded"));
    }

    @PostMapping("/{proposalId}/pilot")
    public ResponseEntity<ApiResponse<PilotLaunchResultDto>> launchPilot(
            @PathVariable Long proposalId,
            @RequestBody PilotLaunchRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.launchPilot(proposalId, request)));
    }

    @PostMapping("/{proposalId}/guaranteed-quote-check")
    public ResponseEntity<ApiResponse<GuaranteedQuoteCheckResult>> evaluateGuaranteedQuote(
            @PathVariable Long proposalId,
            @RequestBody GuaranteedQuoteCheckRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.evaluateGuaranteedQuote(proposalId, request)));
    }

    @PostMapping("/{proposalId}/scale")
    public ResponseEntity<ApiResponse<ProposalDto>> approveScale(
            @PathVariable Long proposalId,
            @RequestBody ScaleDecisionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.approveScale(proposalId, request)));
    }
}
