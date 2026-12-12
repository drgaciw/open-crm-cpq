package com.opencrm.approval.analytics;

import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.PolicyComplianceResponse;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.SlaMetricsResponse;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Read-only approval analytics endpoints under {@code /api/v1/approvals/analytics}:
 * SLA &amp; escalation metrics (DRG-501 / BC-17-02) and policy compliance reporting with CSV export (DRG-504 / BC-17-05).
 */
@RestController
@RequestMapping("/api/v1/approvals/analytics")
@RequiredArgsConstructor
@Tag(name = "Approval Analytics", description = "Read-only SLA metrics and policy compliance reporting")
public class ApprovalAnalyticsController {

    private static final MediaType TEXT_CSV_UTF8 = MediaType.parseMediaType("text/csv; charset=UTF-8");

    private final ApprovalAnalyticsService analyticsService;

    @GetMapping("/sla-metrics")
    @Operation(summary = "Approval SLA turnaround, breach rate, and escalation analytics (DRG-501)")
    public ApiResponse<SlaMetricsResponse> getSlaMetrics(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String tier,
            @RequestParam(required = false) String status) {
        return ApiResponse.success(analyticsService.getSlaMetrics(from, to, tier, status));
    }

    /** Read-only query filters for {@code GET /api/v1/approvals/analytics/policy-compliance}. */
    public record PolicyComplianceQuery(
            String from,
            String to,
            String approverId,
            Long policyId,
            String format) {
    }

    @GetMapping("/policy-compliance")
    @Operation(summary = "Policy exception and approval breach compliance report in JSON or CSV (DRG-504)")
    public ResponseEntity<?> getPolicyCompliance(PolicyComplianceQuery query) {
        String rawFormat = query == null ? null : query.format();
        String normalizedFormat = rawFormat == null || rawFormat.isBlank()
                ? "json" : rawFormat.strip().toLowerCase(Locale.ROOT);
        if (!"json".equals(normalizedFormat) && !"csv".equals(normalizedFormat)) {
            throw new BusinessException("Unsupported export format: " + rawFormat,
                    HttpStatus.BAD_REQUEST, "INVALID_EXPORT_FORMAT");
        }
        PolicyComplianceResponse report = analyticsService.getPolicyCompliance(
                query == null ? null : query.from(),
                query == null ? null : query.to(),
                query == null ? null : query.approverId(),
                query == null ? null : query.policyId());
        if ("csv".equals(normalizedFormat)) {
            String csv = analyticsService.exportPolicyComplianceCsv(report);
            return ResponseEntity.ok()
                    .contentType(TEXT_CSV_UTF8)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"policy-compliance.csv\"")
                    .body(csv);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.success(report));
    }
}
