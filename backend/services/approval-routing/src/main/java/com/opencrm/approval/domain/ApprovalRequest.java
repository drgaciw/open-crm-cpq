package com.opencrm.approval.domain;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Approval request entity with state machine transitions.
 * Ensures explicit state transitions with traceability.
 */
@Entity
@Table(name = "approval_requests", indexes = {
    @Index(name = "idx_approval_quote", columnList = "quote_id"),
    @Index(name = "idx_approval_status", columnList = "status"),
    @Index(name = "idx_approval_type", columnList = "approval_type"),
    @Index(name = "idx_approval_tenant_status", columnList = "tenant_id, status"),
    @Index(name = "idx_approval_tenant_quote", columnList = "tenant_id, quote_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ApprovalRequest extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -8785424969130867258L;
    
    @Column(name = "quote_id", nullable = false)
    private String quoteId;

    /**
     * Entra {@code tid} of the principal that created this request, or the quote's tenant for a Kafka ramp
     * binding; a matrix route stamps it from the token too. Never taken from a header or body. The column is
     * created by V1_14 (approval matrix) and widened to 128 by V1_15 (H4), which owns its semantics: a row with
     * no tenant is refused to every tenant caller. DRG-444 does not add another definition.
     */
    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    /**
     * Account this request belongs to, when known: the principal {@code account_id} claim, or the owning
     * quote's customer after backfill. Null when the account is not known. An account-scoped caller does
     * not see a different account.
     */
    @Column(name = "account_id", length = 255, updatable = false)
    private String accountId;
    
    @Column(name = "line_id")
    private String lineId;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "approval_type", nullable = false, length = 50)
    private ApprovalType approvalType;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private ApprovalStatus status = ApprovalStatus.PENDING;
    
    @Column(name = "requested_discount", precision = 19, scale = 2)
    private BigDecimal requestedDiscount;
    
    @Column(name = "margin_delta", precision = 19, scale = 4)
    private BigDecimal marginDelta;
    
    @Column(name = "currency_code", length = 3)
    private String currencyCode;

    @Column(name = "pricing_fingerprint", length = 64)
    private String pricingFingerprint;

    /** DRG-1025 (A3): Commercial policy version bound to this approval request. */
    @Column(name = "policy_version", length = 64)
    private String policyVersion;

    /** DRG-1025 (A3): Lifecycle revision (quote/amendment/renewal revision) bound to this approval request. */
    @Column(name = "lifecycle_revision", length = 64)
    private String lifecycleRevision;

    /** DRG-1025 (A3): Server-derived commercial calculation digest bound to this approval request. */
    @Column(name = "calculation_digest", length = 128)
    private String calculationDigest;

    /** DRG-1025 (A8): Optional JSON snapshot of per-period evaluated breaches for auditability. */
    @Column(name = "evaluated_periods_json", columnDefinition = "TEXT")
    private String evaluatedPeriodsJson;

    @Column(name = "governing_period")
    private Integer governingPeriod;

    @Column(name = "matrix_id")
    private Long matrixId;

    @Column(name = "matrix_version")
    private Integer matrixVersion;

    @Column(name = "quote_version", length = 64)
    private String quoteVersion;

    @Column(name = "routing_step")
    private Integer routingStep;

    @Enumerated(EnumType.STRING)
    @Column(name = "step_mode", length = 16)
    private MatrixStepMode stepMode;

    @Column(name = "breach_types", length = 200)
    private String breachTypes;
    
    @Column(name = "requester_id", nullable = false)
    private String requesterId;
    
    @Column(name = "approver_id")
    private String approverId;
    
    @Column(name = "approval_tier", length = 50)
    private String approvalTier;
    
    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;
    
    @Column(name = "rejection_reason", columnDefinition = "TEXT")
    private String rejectionReason;
    
    @Column(name = "submitted_at")
    private Instant submittedAt;
    
    @Column(name = "approved_at")
    private Instant approvedAt;
    
    @Column(name = "rejected_at")
    private Instant rejectedAt;

    /** Approver comment on grant or rejection (DRG-444). Rejection also keeps {@link #rejectionReason}. */
    @Column(name = "decision_comment", columnDefinition = "TEXT")
    private String decisionComment;

    /** Instant after which {@link com.opencrm.approval.service.EscalationPath} may advance this request. */
    @Column(name = "sla_deadline")
    private Instant slaDeadline;

    /**
     * Comma-separated tiers from the approval matrix (DRG-443). Null uses the default chain for the
     * current tier.
     */
    @Column(name = "escalation_path", columnDefinition = "TEXT")
    private String escalationPath;

    @Column(name = "escalated_from_tier", length = 50)
    private String escalatedFromTier;

    @Column(name = "escalated_at")
    private Instant escalatedAt;

    /** The request that replaced this one, when {@link ApprovalStatus#SUPERSEDED}. */
    @Column(name = "superseded_by")
    private Long supersededBy;

    @Column(name = "superseded_at")
    private Instant supersededAt;
    
    // State machine transitions
    public void approve(String approverId) {
        if (status != ApprovalStatus.PENDING) {
            throw new IllegalStateException("Can only approve PENDING requests");
        }
        this.status = ApprovalStatus.APPROVED;
        this.approverId = approverId;
        this.approvedAt = Instant.now();
    }
    
    public void reject(String approverId, String rejectionReason) {
        if (status != ApprovalStatus.PENDING) {
            throw new IllegalStateException("Can only reject PENDING requests");
        }
        this.status = ApprovalStatus.REJECTED;
        this.approverId = approverId;
        this.rejectionReason = rejectionReason;
        this.rejectedAt = Instant.now();
    }
    
    public void cancel() {
        if (status == ApprovalStatus.APPROVED || status == ApprovalStatus.REJECTED
                || status == ApprovalStatus.SUPERSEDED) {
            throw new IllegalStateException("Cannot cancel already processed requests");
        }
        this.status = ApprovalStatus.CANCELLED;
    }

    /**
     * Replaces this open request by a newer one for the same quote line (owner decision 9). Only a PENDING request can
     * be superseded: a decided one is history that the new figures do not change.
     */
    public void supersede(Long newerRequestId) {
        if (status != ApprovalStatus.PENDING) {
            throw new IllegalStateException("Can only supersede PENDING requests");
        }
        java.util.Objects.requireNonNull(newerRequestId, "the request that supersedes this one");
        this.status = ApprovalStatus.SUPERSEDED;
        this.supersededBy = newerRequestId;
        this.supersededAt = Instant.now();
    }
}
