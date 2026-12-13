package com.opencrm.product.familyoffer;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferSearchRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateChannelOfferRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateFamilyRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateVariantRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyMigrationResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyProductMigrationRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ProductFamilyDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.SellableVariantDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.WithdrawOfferRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * DRG-1065 (N3.1..N3.2) REST API for Product Families, Sellable Variants, and Dated Channel Offers.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/families")
public class FamilyVariantOfferController {

    private final FamilyVariantOfferService service;

    public FamilyVariantOfferController(FamilyVariantOfferService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ProductFamilyDto>> createFamily(@RequestBody CreateFamilyRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.createFamily(request), "Product family created"));
    }

    @PostMapping("/variants")
    public ResponseEntity<ApiResponse<SellableVariantDto>> createVariant(@RequestBody CreateVariantRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.createVariant(request), "Sellable variant created"));
    }

    @PostMapping("/offers")
    public ResponseEntity<ApiResponse<ChannelOfferDto>> createChannelOffer(
            @RequestBody CreateChannelOfferRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.createChannelOffer(request), "Channel offer created"));
    }

    @PostMapping("/offers/{offerId}/withdraw")
    public ResponseEntity<ApiResponse<ChannelOfferDto>> withdrawOffer(
            @PathVariable Long offerId,
            @RequestBody WithdrawOfferRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.withdrawOffer(offerId, request.cutoffDate())));
    }

    @GetMapping("/offers/search")
    public ResponseEntity<ApiResponse<List<ChannelOfferDto>>> searchOffers(
            @RequestParam String channel,
            @RequestParam String market,
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ResponseEntity.ok(ApiResponse.success(
                service.searchOffers(new ChannelOfferSearchRequest(channel, market, accountId, asOf))));
    }

    @PostMapping("/offers/select")
    public ResponseEntity<ApiResponse<OfferSelectionResultDto>> selectOffer(@RequestBody OfferSelectionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.selectOffer(request)));
    }

    @PostMapping("/legacy/migrate")
    public ResponseEntity<ApiResponse<LegacyMigrationResultDto>> migrateLegacySingleSku(
            @RequestBody LegacyProductMigrationRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.migrateLegacySingleSku(request)));
    }
}
