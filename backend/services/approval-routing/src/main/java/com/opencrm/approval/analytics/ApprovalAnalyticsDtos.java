package com.opencrm.approval.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read-only response records for approval SLA & escalation analytics (DRG-501 / BC-17-02)
 * and policy compliance reporting (DRG-504 / BC-17-05).
 */
public final class ApprovalAnalyticsDtos {

    private ApprovalAnalyticsDtos() {
    }

    public record SlaMetricsResponse(
            String tenantId,
            Instant from,
            Instant to,
            String tierFilter,
            String statusFilter,
            long totalRequests,
            long decidedCount,
            long pendingCount,
            long approvedCount,
            long rejectedCount,
            BigDecimal averageTurnaroundHours,
            BigDecimal p50TurnaroundHours,
            BigDecimal p95TurnaroundHours,
            long slaTrackedCount,
            long slaMetCount,
            long slaBreachedCount,
            BigDecimal slaBreachRate,
            long escalatedCount,
            BigDecimal escalationRate,
            List<TierSlaBreakdown> byTier) {
    }

    public record TierSlaBreakdown(
            String tier,
            long totalRequests,
            long decidedCount,
            BigDecimal averageTurnaroundHours,
            long slaTrackedCount,
            long slaMetCount,
            long slaBreachedCount,
            BigDecimal slaBreachRate,
            long escalatedCount,
            long escalatedFromCount) {
    }

    public record PolicyComplianceResponse(
            String tenantId,
            Instant from,
            Instant to,
            String approverIdFilter,
            Long policyIdFilter,
            long totalPolicyExceptions,
            long activePolicyExceptions,
            long expiredPolicyExceptions,
            long totalApprovalRequests,
            long approvedCount,
            long rejectedCount,
            long pendingCount,
            List<ApproverComplianceSummary> byApprover,
            List<PolicyReasonSummary> byPolicyAndReason,
            List<ComplianceDetailRow> entries) {
    }

    public record ApproverComplianceSummary(
            String approverId,
            long exceptionCount,
            long approvalRequestCount,
            long approvedCount,
            long rejectedCount) {
    }

    public record PolicyReasonSummary(
            String category,
            String key,
            long count) {
    }

    public record ComplianceDetailRow(
            String recordType,
            Long recordId,
            String quoteId,
            Long policyId,
            String approverId,
            String approvalTier,
            String status,
            String breachTypes,
            String reasonOrJustification,
            Instant recordedAt,
            Instant expiresAt) {
    }
}
