package com.opencrm.crm.fields;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

/**
 * ADR-031 D-06 saved views under {@code /api/v1/saved-views/**}. Shares the field registry's publication
 * guard ({@link FieldDefinitionController.FixtureAccess}): until the owner lifts {@code FIELD_REGISTRY_NOT_READY}
 * (docs/uat/crm-field-registry-publication.md), every route answers 503. Gateway predicates and
 * contract-matrix rows are a later DRG-901 slice.
 */
@RestController
@Validated
@RequestMapping("/api/v1/saved-views")
@RequiredArgsConstructor
@Tag(name = "Saved views", description = "Saved list views over standard and custom fields for fixture tenants")
public class SavedViewController {

    private final SavedViewService savedViewService;
    private final Optional<FieldDefinitionController.FixtureAccess> fixtureAccess;

    @ModelAttribute
    void requireFixtureAccess() {
        if (fixtureAccess.isEmpty()) {
            throw new BusinessException("The custom field registry is not available yet",
                    HttpStatus.SERVICE_UNAVAILABLE, "FIELD_REGISTRY_NOT_READY");
        }
    }

    @GetMapping
    @Operation(summary = "List the caller's own views and views shared in the tenant")
    public ApiResponse<List<SavedViewResponse>> list(
            @RequestParam String tenant,
            @RequestParam FieldEntityKind entity) {
        return ApiResponse.success(savedViewService.list(tenant, entity));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Save a view. The caller becomes its owner")
    public ApiResponse<SavedViewResponse> create(
            @RequestParam String tenant,
            @Valid @RequestBody SavedViewCreateRequest request) {
        return ApiResponse.success(savedViewService.create(tenant, request), "Saved view created");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one view the caller owns or that is shared in the tenant")
    public ApiResponse<SavedViewResponse> get(
            @RequestParam String tenant,
            @PathVariable long id) {
        return ApiResponse.success(savedViewService.get(tenant, id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Rename, reshare or change a view. Owner only")
    public ApiResponse<SavedViewResponse> update(
            @RequestParam String tenant,
            @PathVariable long id,
            @Valid @RequestBody SavedViewUpdateRequest request) {
        return ApiResponse.success(savedViewService.update(tenant, id, request), "Saved view updated");
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a view. Owner only")
    public void delete(
            @RequestParam String tenant,
            @PathVariable long id) {
        savedViewService.delete(tenant, id);
    }
}
