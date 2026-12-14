package com.opencrm.product.schemaversion;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.PinSchemaReleaseRequest;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.ResolvedAttributeSchemaDto;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-419 (A2.1..A2.2) REST API for versioned attribute schema releases.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/attribute-schemas")
public class AttributeSchemaReleaseController {

    private final AttributeSchemaVersioningService service;

    public AttributeSchemaReleaseController(AttributeSchemaVersioningService service) {
        this.service = service;
    }

    @PostMapping("/releases")
    public ResponseEntity<ApiResponse<ResolvedAttributeSchemaDto>> pinRelease(
            @RequestBody PinSchemaReleaseRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.pinRelease(request), "Attribute schema release pinned"));
    }

    @GetMapping("/releases/{releaseId}")
    public ResponseEntity<ApiResponse<ResolvedAttributeSchemaDto>> getPinnedRelease(
            @PathVariable String releaseId) {
        return ResponseEntity.ok(ApiResponse.success(service.getPinnedRelease(releaseId)));
    }
}
