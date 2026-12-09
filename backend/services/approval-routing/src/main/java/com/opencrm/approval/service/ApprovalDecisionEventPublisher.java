package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import com.opencrm.common.event.dto.ApprovalRejectedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Single emitter in {@code approval-routing} for approval decision outbox events (DRG-1000 / ADR-018 D9).
 *
 * <p>Shared by both {@link ApprovalService} (quote / matrix approvals) and
 * {@link com.opencrm.approval.amendment.AmendmentApprovalService} (commercial amendment approvals) so
 * every decision publishes through exactly one call site per contract in {@link EventContractRegistry}.</p>
 */
@Service
@RequiredArgsConstructor
public class ApprovalDecisionEventPublisher {

    private final OutboxEventPublisher outboxEventPublisher;

    public ApprovalGrantedEvent emitGranted(ApprovalRequest saved) {
        ApprovalGrantedEvent granted = grantedEvent(saved);
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.APPROVAL_GRANTED_V1,
                granted);
        return granted;
    }

    public ApprovalRejected emitRejected(ApprovalRequest saved, String rejectionReason) {
        ApprovalRejectedEvent quoteEvent = new ApprovalRejectedEvent(
                saved.getQuoteId(),
                saved.getRejectedAt(),
                rejectionReason,
                "REVISE_QUOTE"
        );
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.QUOTE_APPROVAL_REJECTED_V1,
                quoteEvent
        );
        ApprovalRejected rejected = rejectedEvent(saved);
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.APPROVAL_REJECTED_V1,
                rejected);
        return rejected;
    }

    public static ApprovalGrantedEvent grantedEvent(ApprovalRequest saved) {
        return new ApprovalGrantedEvent(
                saved.getId(),
                saved.getQuoteId(),
                saved.getApproverId(),
                saved.getApprovalTier(),
                saved.getDecisionComment(),
                saved.getApprovedAt());
    }

    public static ApprovalRejected rejectedEvent(ApprovalRequest saved) {
        return new ApprovalRejected(
                saved.getId(),
                saved.getQuoteId(),
                saved.getApproverId(),
                saved.getApprovalTier(),
                saved.getDecisionComment(),
                saved.getRejectedAt());
    }
}
