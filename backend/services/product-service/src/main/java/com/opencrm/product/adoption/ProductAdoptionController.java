package com.opencrm.product.adoption;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelRequest;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelResultDto;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalRequest;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalResultDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-1068 (N6.1..N6.2) REST API for adoption funnel measurement and deduplicated retirement review proposals.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/adoption")
public class ProductAdoptionController {

    private final ProductAdoptionService service;

    public ProductAdoptionController(ProductAdoptionService service) {
        this.service = service;
    }

    @PostMapping("/funnel")
    public ResponseEntity<ApiResponse<AdoptionFunnelResultDto>> measureAdoptionFunnel(
            @RequestBody AdoptionFunnelRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.measureAdoptionFunnel(request)));
    }

    @PostMapping("/retirement-proposal")
    public ResponseEntity<ApiResponse<RetirementProposalResultDto>> proposeRetirementReview(
            @RequestBody RetirementProposalRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.proposeRetirementReview(request)));
    }
}
