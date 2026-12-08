package com.opencrm.contract.usage.provenance;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.AttestReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingResponse;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CreateSnapshotRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.MeterReadingDisputeDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.OpenMeterDisputeRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.TrueUpMeterSnapshotDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.UsageReadingProvenanceDto;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-570 REST API for meter reading provenance, attestation, correction, frozen SHA-256 true-up
 * snapshots, and pre-/post-freeze disputes.
 */
@RestController
@RequestMapping(MeterProvenanceController.BASE_PATH)
@Tag(name = "Usage Meter Provenance", description = "DRG-570 meter reading attestation, correction, snapshots, and disputes")
public class MeterProvenanceController {

    public static final String BASE_PATH = "/api/v1/contracts/usage-provenance";

    private final MeterProvenanceAndSnapshotService service;

    public MeterProvenanceController(MeterProvenanceAndSnapshotService service) {
        this.service = service;
    }

    @GetMapping("/readings/{usageRecordId}")
    @Operation(summary = "Get usage reading provenance")
    public ApiResponse<UsageReadingProvenanceDto> getReading(@PathVariable UUID usageRecordId) {
        return ApiResponse.success(service.getReading(CallerTenant.required(), usageRecordId));
    }

    @PostMapping("/readings/{usageRecordId}/attest")
    @Operation(summary = "Attest a PROVISIONAL usage reading (Admin only)")
    public ApiResponse<UsageReadingProvenanceDto> attestReading(
            @PathVariable UUID usageRecordId,
            @Valid @RequestBody AttestReadingRequest request) {
        return ApiResponse.success(
                service.attestReading(CallerTenant.required(), requireCallerActor(), usageRecordId, request),
                "Usage reading attested");
    }

    @PostMapping("/readings/{usageRecordId}/correct")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Supersede a usage reading with a new PROVISIONAL reading without mutating prior quantity/digest (Admin only)")
    public ApiResponse<CorrectReadingResponse> correctReading(
            @PathVariable UUID usageRecordId,
            @Valid @RequestBody CorrectReadingRequest request) {
        return ApiResponse.success(
                service.correctReading(CallerTenant.required(), requireCallerActor(), usageRecordId, request),
                "Usage reading superseded");
    }

    @PostMapping("/snapshots")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an OPEN true-up meter snapshot (Admin only)")
    public ApiResponse<TrueUpMeterSnapshotDto> createSnapshot(@Valid @RequestBody CreateSnapshotRequest request) {
        return ApiResponse.success(
                service.createSnapshot(CallerTenant.required(), requireCallerActor(), request),
                "True-up meter snapshot created");
    }

    @GetMapping("/snapshots/{snapshotId}")
    @Operation(summary = "Read a true-up meter snapshot and its pinned readings")
    public ApiResponse<TrueUpMeterSnapshotDto> getSnapshot(@PathVariable UUID snapshotId) {
        return ApiResponse.success(service.getSnapshot(CallerTenant.required(), snapshotId));
    }

    @PostMapping("/snapshots/{snapshotId}/freeze")
    @Operation(summary = "Freeze a true-up meter snapshot with deterministic SHA-256 contentHash (Admin only)")
    public ApiResponse<TrueUpMeterSnapshotDto> freezeSnapshot(@PathVariable UUID snapshotId) {
        return ApiResponse.success(
                service.freezeSnapshot(CallerTenant.required(), requireCallerActor(), snapshotId),
                "True-up meter snapshot frozen");
    }

    @PostMapping("/disputes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Open a pre- or post-freeze meter reading dispute (commercial roles)")
    public ApiResponse<MeterReadingDisputeDto> openDispute(@Valid @RequestBody OpenMeterDisputeRequest request) {
        return ApiResponse.success(
                service.openDispute(CallerTenant.required(), requireCallerActor(), request),
                "Meter reading dispute opened");
    }

    @GetMapping("/readings/{usageRecordId}/disputes")
    @Operation(summary = "List disputes for a usage reading")
    public ApiResponse<List<MeterReadingDisputeDto>> listDisputes(@PathVariable UUID usageRecordId) {
        return ApiResponse.success(service.listDisputesForRecord(CallerTenant.required(), usageRecordId));
    }

    private static String requireCallerActor() {
        Caller caller = SecurityUtils.getCurrentCaller()
                .orElseThrow(() -> new BusinessException(
                        "Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED"));
        return caller.actorId();
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + fields,
                MeterProvenanceAndSnapshotService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed meter provenance request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
