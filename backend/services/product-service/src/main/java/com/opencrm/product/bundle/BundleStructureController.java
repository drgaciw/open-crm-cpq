package com.opencrm.product.bundle;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.catalog.CatalogHttpCache;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** ComposeBundle and ResolveBundle (DRG-420 / BC-01-03). Compose is Admin-only (CatalogPutAuthorization). */
@RestController
@RequestMapping("/api/v1/product-bundles")
@RequiredArgsConstructor
@Tag(name = "Bundle Structure", description = "Compose and resolve bundle component trees")
public class BundleStructureController {

    private final BundleStructureService structureService;

    @PutMapping("/{id}/structure")
    @Operation(summary = "ComposeBundle — replace the bundle's components and emit BundleComposed")
    public ApiResponse<ResolvedBundleDto> compose(
            @PathVariable Long id,
            @Valid @RequestBody ComposeBundleRequest request) {
        return ApiResponse.success(structureService.compose(id, request), "Bundle composed");
    }

    @GetMapping("/{id}/resolve")
    @Operation(summary = "ResolveBundle — expand a bundle to its component tree")
    public ResponseEntity<ApiResponse<ResolvedBundleDto>> resolve(@PathVariable Long id) {
        ResolvedBundleDto resolved = structureService.resolve(id);
        return CatalogHttpCache.contentHashed(ApiResponse.success(resolved), resolved);
    }
}
