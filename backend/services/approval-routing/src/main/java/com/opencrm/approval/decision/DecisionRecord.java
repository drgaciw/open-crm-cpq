package com.opencrm.approval.decision;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

/**
 * DRG-310 / BC-20-02. One who/what/why record of a commercial decision: who decided ({@code approverId}), what
 * ({@code verdict} on {@code quoteId} at {@code quoteVersion}, against {@code thresholds}) and why
 * ({@code rationale}). Linked to the rest of the quote's event chain by {@code correlationId}. Append-only: the
 * table refuses updates and deletes (V1_18).
 *
 * <p>The decision id is the row's {@code uuid}; it is the id the DecisionRecorded event carries.
 */
@Entity
@Table(name = "decision_records")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class DecisionRecord extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_type", nullable = false, length = 32, updatable = false)
    private DecisionType decisionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict", nullable = false, length = 32, updatable = false)
    private DecisionVerdict verdict;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private String quoteId;

    @Column(name = "quote_version", length = 64, updatable = false)
    private String quoteVersion;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "approval_request_id", updatable = false)
    private Long approvalRequestId;

    @Column(name = "approver_id", updatable = false)
    private String approverId;

    @Column(name = "rationale", columnDefinition = "TEXT", updatable = false)
    private String rationale;

    /** The routed limits and figures as JSON ({@code DecisionRecordedEvent.Thresholds}). */
    @Column(name = "thresholds", columnDefinition = "TEXT", updatable = false)
    private String thresholds;

    @Column(name = "correlation_id", nullable = false, length = 200, updatable = false)
    private String correlationId;

    @Column(name = "source_event_type", nullable = false, length = 64, updatable = false)
    private String sourceEventType;

    @Column(name = "source_event_id", nullable = false, length = 200, updatable = false)
    private String sourceEventId;

    @Column(name = "decided_at", updatable = false)
    private Instant decidedAt;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    /** The decision id: this row's {@code uuid}. */
    public String getDecisionId() {
        return getUuid();
    }
}
