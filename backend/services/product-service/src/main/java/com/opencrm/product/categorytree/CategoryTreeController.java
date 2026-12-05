package com.opencrm.product.categorytree;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** DRG-419. Under {@code /api/v1/catalog}, which the gateway already routes. Writes are Admin-only. */
@RestController
@RequestMapping("/api/v1/catalog/category-tree")
@RequiredArgsConstructor
@Tag(name = "Category tree", description = "Multi-level product classification and its attribute schemas")
public class CategoryTreeController {

    private final CategoryTreeService categoryTreeService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a category node")
    public ApiResponse<CategoryNodeDto> create(@Valid @RequestBody CategoryNodeCreateRequest request) {
        return ApiResponse.success(categoryTreeService.createNode(request), "Category created");
    }

    @GetMapping
    @Operation(summary = "Get the caller's category tree")
    public ApiResponse<List<CategoryNodeDto>> tree() {
        return ApiResponse.success(categoryTreeService.getTree());
    }

    @PutMapping("/{nodeId}/attributes/{attributeId}")
    @Operation(summary = "Assign an attribute to a category node and its subtree")
    public ApiResponse<AttributeSchemaDto> assignAttribute(
            @PathVariable Long nodeId, @PathVariable Long attributeId) {
        return ApiResponse.success(
                categoryTreeService.assignAttribute(nodeId, attributeId), "Attribute assigned");
    }

    @GetMapping("/{nodeId}/attribute-schema")
    @Operation(summary = "Get a category node's attribute schema")
    public ApiResponse<AttributeSchemaDto> schema(@PathVariable Long nodeId) {
        return ApiResponse.success(categoryTreeService.getNodeSchema(nodeId));
    }
}
