package com.opencrm.approval.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.MatrixStepMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * API-boundary DTO for approval-routing {@code ApprovalRequest}.
 * Wire fields required by quote-service {@code RoutingApprovalDto} are always present;
 * entity {@code deleted} is intentionally omitted.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApprovalRequestDto {

    private Long id;
    private String uuid;
    /** String quote id — matches routing entity / RoutingApprovalDto (not Long). */
    private String quoteId;
    private String lineId;
    private ApprovalType approvalType;
    private ApprovalStatus status;
    private BigDecimal requestedDiscount;
    private BigDecimal marginDelta;
    private String currencyCode;
    private String pricingFingerprint;
    private String policyVersion;
    private String lifecycleRevision;
    private String calculationDigest;
    private String evaluatedPeriodsJson;
    private Integer governingPeriod;
    private String tenantId;
    private Long matrixId;
    private Integer matrixVersion;
    private String quoteVersion;
    private Integer routingStep;
    private MatrixStepMode stepMode;
    private String breachTypes;
    private String requesterId;
    private String approverId;
    private String approvalTier;
    private String reason;
    private String rejectionReason;
    private Instant submittedAt;
    private Instant approvedAt;
    private Instant rejectedAt;
    /** Set when the status is SUPERSEDED: the request that replaced this one, and when. */
    private Long supersededBy;
    private Instant supersededAt;
    private String decisionComment;
    private Instant slaDeadline;
    private String escalationPath;
    private String escalatedFromTier;
    private Instant escalatedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;
    private Long version;
}
