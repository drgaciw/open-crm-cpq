package com.opencrm.product.modelversion;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * BC-18-01 ModelVersion API (DRG-314; ADR-040 Proposed). There is no create endpoint: versions are recorded by
 * the artefact owners' wiring (P1b option ii). POSTs are Admin-only ({@code ModelVersionWriteAuthorization}); GETs are
 * open to any authenticated caller of the same tenant.
 */
@RestController
@RequestMapping("/api/v1/model-versions")
@RequiredArgsConstructor
@Tag(name = "Model versions", description = "BC-18 model versions: tags, activation and the active version")
public class ModelVersionController {

    private final ModelVersionService modelVersionService;

    @GetMapping("/active")
    @Operation(summary = "GetActiveVersion: the version live for an artefact in an environment (404 if none)")
    public ApiResponse<ActiveVersionDto> active(
            @RequestParam ArtefactType artefactType,
            @RequestParam String artefactKey,
            @RequestParam(defaultValue = ModelVersionService.SEEDED_ENVIRONMENT) String environment) {
        return ApiResponse.success(modelVersionService.getActive(artefactType, artefactKey, environment));
    }

    @GetMapping("/{versionId}")
    @Operation(summary = "Get a model version by id")
    public ApiResponse<ModelVersionDto> get(@PathVariable String versionId) {
        return ApiResponse.success(modelVersionService.get(versionId));
    }

    @PostMapping("/{versionId}/tags")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "TagVersion: add a label to a version (labels are never moved)")
    public ApiResponse<ModelVersionDto> tag(@PathVariable String versionId,
                                            @Valid @RequestBody TagVersionRequest request) {
        return ApiResponse.success(modelVersionService.tag(versionId, request.tag()), "Version tagged");
    }

    @PostMapping("/{versionId}/activations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "ActivateVersion: make the version live in an environment")
    public ApiResponse<ActiveVersionDto> activate(@PathVariable String versionId,
                                                  @Valid @RequestBody ActivateVersionRequest request) {
        return ApiResponse.success(modelVersionService.activate(versionId, request.environment()),
                "Version activated");
    }
}
