package com.opencrm.product.categorytree;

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

/** DRG-419: a product's place in the CategoryTree and the attribute schema that follows from it. */
@RestController
@RequestMapping("/api/v1/products/{productId}")
@RequiredArgsConstructor
@Tag(name = "Category tree", description = "Multi-level product classification and its attribute schemas")
public class ProductCategoryNodeController {

    private final CategoryTreeService categoryTreeService;

    @PutMapping("/category-node")
    @Operation(summary = "Place a product in a category node")
    public ApiResponse<ProductCategoryNodeDto> place(
            @PathVariable Long productId, @Valid @RequestBody ProductCategoryNodeRequest request) {
        return ApiResponse.success(
                categoryTreeService.placeProduct(productId, request.categoryNodeId()), "Product placed");
    }

    @GetMapping("/attribute-schema")
    @Operation(summary = "Get a product's attribute schema")
    public ApiResponse<AttributeSchemaDto> schema(@PathVariable Long productId) {
        return ApiResponse.success(categoryTreeService.getProductSchema(productId));
    }
}
