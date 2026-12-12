package com.opencrm.pricing.commitment;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(CommitmentController.PATH)
@RequiredArgsConstructor
public class CommitmentController {
    static final String PATH = "/api/v1/pricing/commitments";
    private final CommitmentPreview service;

    @PostMapping("/preview")
    @Operation(summary = "Preview minimum spend at low, expected and high usage using pinned USD schedules")
    public ApiResponse<CommitmentPreview.Preview> preview(@RequestBody CommitmentPreview.Request request) {
        String tenant = SecurityUtils.getCurrentUser().map(UserContext::getTenantId).filter(t -> !t.isBlank())
                .orElseThrow(() -> new BusinessException("Verified tenant required", HttpStatus.FORBIDDEN,
                        "TENANT_REQUIRED"));
        return ApiResponse.success(service.preview(tenant.strip(), request));
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ApiResponse<Void> malformed() {
        return ApiResponse.error("Malformed commitment request", "INVALID_MINIMUM_SPEND", null);
    }
}
