package com.opencrm.contract.commitment;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping(CommitmentController.PATH)
@RequiredArgsConstructor
public class CommitmentController {
    static final String PATH = "/api/v1/contracts/commitments";
    private final MinimumSpendService service;
    private final CommitmentCloseAuditor auditor;

    @PostMapping("/close")
    @Operation(summary = "Admin: close or correct a recorded minimum-spend period",
            description = "CAM selects the latest recorded agreement version and billed statement for the "
                    + "tenant, agreement ID and period start. Unknown versions or periods return 404. "
                    + "A stale version or mismatched optional revision, supersedes or billedEvidenceRef "
                    + "assertion returns 409. Retries replay the settlement; new statements create linked corrections.")
    public ApiResponse<Settlement> close(@RequestBody ClosePeriod request) {
        var user = SecurityUtils.getCurrentUser().orElseThrow(CommitmentController::forbidden);
        return ApiResponse.success(service.close(tenant(user), user.getUserId(), request));
    }

    @GetMapping("/settlements/{agreement}/{start}/{revision}")
    @Operation(summary = "Admin or CFO: inspect a settlement, its source evidence and Billing event")
    public ApiResponse<Settlement> get(@PathVariable String agreement,
                                       @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                                       @PathVariable int revision) {
        var user = SecurityUtils.getCurrentUser().orElseThrow(CommitmentController::forbidden);
        return ApiResponse.success(service.get(tenant(user), agreement, start, revision));
    }

    private static UUID tenant(UserContext user) {
        UUID verified = verifiedTenant(user);
        if (verified == null) throw forbidden();
        return verified;
    }

    private static UUID verifiedTenant(UserContext user) {
        String tid = user.getTenantId();
        if (tid == null || tid.length() != 36) return null;
        try {
            UUID parsed = UUID.fromString(tid);
            return parsed.toString().equalsIgnoreCase(tid) ? parsed : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static BusinessException forbidden() {
        return new BusinessException("Verified tenant required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ApiResponse<Void> malformed() {
        SecurityUtils.getCurrentUser().ifPresent(user -> auditor.malformed(verifiedTenant(user), user.getUserId()));
        return ApiResponse.error("Malformed commitment request", "INVALID_MINIMUM_SPEND", null);
    }
}
