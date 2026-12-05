package com.opencrm.product.classification;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-493 / BC-15-01. PUT is ClassifyProduct (Admin-only, {@code ProductClassificationAuthorization});
 * GET is GetClassification, the read BC-08 order orchestration is meant to use.
 */
@RestController
@RequestMapping("/api/v1/products/{productId}/classification")
@RequiredArgsConstructor
@Tag(name = "Product classification", description = "Export classification (ECCN, HS code, country of origin)")
public class ProductClassificationController {

    private final ProductClassificationService classificationService;

    @PutMapping
    @Operation(summary = "Classify a product (publishes cpq.product.classified)")
    public ApiResponse<ProductClassificationDto> classify(
            @PathVariable Long productId,
            @Valid @RequestBody ClassifyProductRequest request) {
        return ApiResponse.success(classificationService.classify(productId, request), "Product classified");
    }

    @GetMapping
    @Operation(summary = "Get a product's export classification")
    public ApiResponse<ProductClassificationDto> get(@PathVariable Long productId) {
        return ApiResponse.success(classificationService.get(productId));
    }
}
