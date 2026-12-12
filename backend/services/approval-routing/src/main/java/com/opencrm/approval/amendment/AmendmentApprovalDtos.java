package com.opencrm.approval.amendment;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * DRG-560 amendment commercial approval and revision-supersession DTOs.
 */
public final class AmendmentApprovalDtos {

    private AmendmentApprovalDtos() {
    }

    /**
     * Evaluate OQ17 triggers and submit a {@link ApprovalType#CONTRACT_MODIFICATION} row if required.
     *
     * <p>When no OQ17 trigger fires, zero rows are persisted and {@code approvalRequired=false},
     * {@code approvalRef=null} is returned.</p>
     *
     * <p>{@code overrideTriggered}, {@code backdatingTriggered}, {@code arrDelta},
     * {@code financeThresholdAmount} and {@code arrDeltaCheckRequested} are ignored. The service
     * recomputes them from the persisted quote and policy. They remain so older callers still bind.</p>
     */
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record EvaluateAndSubmitRequest(
            @NotBlank String quoteId,
            @NotBlank String quoteTenantId,
            @NotBlank String actingUserId,
            String quoteVersion,
            String currencyCode,
            Boolean overrideTriggered,
            Boolean backdatingTriggered,
            BigDecimal arrDelta,
            BigDecimal financeThresholdAmount,
            Boolean arrDeltaCheckRequested,
            String reason
    ) {
        @JsonAnySetter
        void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("Unknown property '" + name + "' is not allowed");
        }
    }

    /** Result of evaluating OQ17 triggers and optionally creating a CONTRACT_MODIFICATION row. */
    public record EvaluateAndSubmitResponse(
            boolean approvalRequired,
            String approvalRef,
            Long approvalId,
            String approvalTier,
            ApprovalStatus status,
            List<String> breachTypes,
            int supersededCount
    ) {
    }

    /** Request to supersede all open PENDING CONTRACT_MODIFICATION approvals on amendment revision. */
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record SupersedePendingRequest(
            @NotBlank String quoteId,
            @NotBlank String quoteTenantId,
            @NotBlank String newRevisionRef
    ) {
        @JsonAnySetter
        void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("Unknown property '" + name + "' is not allowed");
        }
    }

    /** Result of superseding open PENDING CONTRACT_MODIFICATION rows on revision. */
    public record SupersedePendingResponse(
            String quoteId,
            String newRevisionRef,
            int supersededCount,
            List<Long> supersededIds
    ) {
    }

    /** Decision body for approving or rejecting an amendment approval row. */
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record DecisionRequest(
            String comment,
            String reason
    ) {
        @JsonAnySetter
        void rejectUnknown(String name, Object value) {
            throw new IllegalArgumentException("Unknown property '" + name + "' is not allowed");
        }
    }

    /** DTO projection of a CONTRACT_MODIFICATION row in {@code approval_requests}. */
    public record AmendmentApprovalView(
            Long id,
            String approvalRef,
            String quoteId,
            String tenantId,
            String lineId,
            ApprovalType approvalType,
            ApprovalStatus status,
            String approvalTier,
            String breachTypes,
            String quoteVersion,
            String currencyCode,
            String requesterId,
            String approverId,
            String reason,
            String decisionComment,
            String rejectionReason,
            Long supersededBy,
            Instant submittedAt,
            Instant approvedAt,
            Instant rejectedAt,
            Instant supersededAt
    ) {
    }
}
