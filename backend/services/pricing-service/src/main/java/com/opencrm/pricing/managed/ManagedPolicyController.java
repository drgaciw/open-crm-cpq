package com.opencrm.pricing.managed;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Managed pricing revisions under {@code /api/v1/rule-sets/managed}. Compare and ordinary execute stay with pricing
 * execution. Rollback is {@code POST} of a previous definition, which creates a new draft.
 */
@RestController
@RequestMapping(ManagedPolicyController.PATH)
@Tag(name = "Managed rule sets", description = "Tenant-scoped immutable pricing policy revisions")
public class ManagedPolicyController {

    public static final String PATH = "/api/v1/rule-sets/managed";

    private final PolicyRegistry registry;
    private final ManagedPolicyCommands commands;

    public ManagedPolicyController(PolicyRegistry registry, ManagedPolicyCommands commands) {
        this.registry = registry;
        this.commands = commands;
    }

    @GetMapping
    @Operation(summary = "List managed policy revisions, including history")
    public ApiResponse<List<PolicyRevision>> list() {
        return ApiResponse.success(registry.history());
    }

    @PostMapping
    @Operation(summary = "Create a draft revision, or clone a previous snapshot for rollback")
    public ResponseEntity<ApiResponse<PolicyRevision>> create(@RequestBody JsonNode body) {
        PolicyRevision created = registry.createDraft(commands.definition(body));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Managed policy draft created"));
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Submit a draft. Requires the stored digest.")
    public ApiResponse<PolicyRevision> submit(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.success(registry.submit(id, commands.digest(body)), "Managed policy submitted");
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve a submitted revision. Requires the stored digest and a different human.")
    public ApiResponse<PolicyRevision> approve(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.success(registry.approve(id, commands.digest(body)), "Managed policy approved");
    }

    @PostMapping("/{id}/publish")
    @Operation(summary = "Publish an approved revision when the tenant is on the managed allowlist and line rules are on")
    public ApiResponse<PolicyRevision> publish(@PathVariable long id, @RequestBody JsonNode body) {
        return ApiResponse.success(registry.publish(id, commands.digest(body)), "Managed policy published");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed managed policy request", PolicyRegistry.MALFORMED_REQUEST, MDC.get("traceId")));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> badPath(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Invalid parameter: " + ex.getName(), "INVALID_PARAMETER", MDC.get("traceId")));
    }
}
