package com.opencrm.approval.pooling;

import com.opencrm.common.dto.ApiResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Read-only evaluation for calculation and replay. No approval is created here. */
@RestController
public class PoolApprovalController {
    @PostMapping("/api/v1/approvals/internal/pool-evaluation")
    public ApiResponse<PoolApprovalRouting.Decision> evaluate(@RequestBody PoolApprovalRouting.Facts facts) {
        return ApiResponse.success(PoolApprovalRouting.evaluate(facts));
    }
}
