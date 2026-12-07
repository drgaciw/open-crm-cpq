package com.opencrm.approval.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalTimelineEntry;
import com.opencrm.approval.domain.ApprovalTimelineKind;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.ApprovalTimelineRepository;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DecisionRecordedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DRG-310 / BC-20-02. RecordDecision: persists one {@link DecisionRecord} for an approval verdict and writes
 * {@code DecisionRecorded} to the outbox in the same transaction. This class is the contract's single emission
 * point (ADR-018 D9).
 *
 * <p>The source events carry who decided and when, but not the limits or the quote version, so both are read from
 * this schema: the thresholds from the routed {@link ApprovalRequest}, the quote version from the decision's
 * approval-history row (the version the decider acted on) or, failing that, the version the request was routed for.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class DecisionRecordService {

    static final String AGGREGATE_TYPE = "DecisionRecord";

    private final DecisionRecordRepository decisionRecordRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ApprovalTimelineRepository timelineRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final ObjectMapper objectMapper;

    /** One approval decision as it arrived, with the envelope it arrived in. */
    public record ApprovalDecision(
            DecisionVerdict verdict,
            Long approvalRequestId,
            String quoteId,
            String approverId,
            String rationale,
            Instant decidedAt,
            String sourceEventType,
            String sourceEventId,
            String correlationId) {
    }

    /**
     * Records {@code decision} unless the same verdict on the same approval is already recorded.
     *
     * @return the record, or {@code null} when it was a duplicate
     * @throws NonRetryableEventException if this schema has no such approval request
     */
    public DecisionRecord recordApprovalDecision(ApprovalDecision decision) {
        if (decisionRecordRepository.existsByApprovalRequestIdAndVerdict(
                decision.approvalRequestId(), decision.verdict())) {
            log.info("Decision {} on approval {} is already recorded; skipping {}", decision.verdict(),
                    decision.approvalRequestId(), decision.sourceEventId());
            return null;
        }
        ApprovalRequest approval = approvalRequestRepository.findById(decision.approvalRequestId())
                .orElseThrow(() -> new NonRetryableEventException("Decision on unknown approval request "
                        + decision.approvalRequestId() + " for quote " + decision.quoteId()));

        DecisionRecordedEvent.Thresholds thresholds = thresholdsOf(approval);
        Instant recordedAt = Instant.now();
        DecisionRecord record = DecisionRecord.builder()
                .decisionType(DecisionType.APPROVAL)
                .verdict(decision.verdict())
                .quoteId(decision.quoteId())
                .quoteVersion(quoteVersionOf(approval, decision.verdict()))
                .tenantId(approval.getTenantId())
                .approvalRequestId(approval.getId())
                .approverId(decision.approverId())
                .rationale(decision.rationale())
                .thresholds(toJson(thresholds))
                .correlationId(decision.correlationId())
                .sourceEventType(decision.sourceEventType())
                .sourceEventId(decision.sourceEventId())
                .decidedAt(decision.decidedAt())
                .recordedAt(recordedAt)
                .build();
        record.setUuid(UUID.randomUUID().toString());
        record.setCreatedAt(recordedAt);
        DecisionRecord saved = decisionRecordRepository.save(record);

        DecisionRecordedEvent recorded = new DecisionRecordedEvent(
                saved.getDecisionId(),
                saved.getDecisionType().name(),
                saved.getVerdict().name(),
                saved.getQuoteId(),
                saved.getQuoteVersion(),
                saved.getTenantId(),
                saved.getApprovalRequestId(),
                saved.getApproverId(),
                saved.getRationale(),
                thresholds,
                saved.getCorrelationId(),
                saved.getSourceEventType(),
                saved.getSourceEventId(),
                saved.getDecidedAt(),
                saved.getRecordedAt());
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                saved.getQuoteId(),
                EventContractRegistry.DECISION_RECORDED_V1,
                recorded);
        log.info("Recorded {} decision {} on approval {} for quote {} (correlation {})", saved.getVerdict(),
                saved.getDecisionId(), saved.getApprovalRequestId(), saved.getQuoteId(), saved.getCorrelationId());
        return saved;
    }

    private static DecisionRecordedEvent.Thresholds thresholdsOf(ApprovalRequest approval) {
        return new DecisionRecordedEvent.Thresholds(
                approval.getApprovalTier(),
                approval.getApprovalType() == null ? null : approval.getApprovalType().name(),
                plain(approval.getRequestedDiscount()),
                plain(approval.getMarginDelta()),
                approval.getCurrencyCode(),
                approval.getBreachTypes(),
                approval.getMatrixId(),
                approval.getMatrixVersion(),
                approval.getRoutingStep(),
                approval.getPricingFingerprint(),
                approval.getGoverningPeriod());
    }

    /** The version on the newest history row for this verdict that has one, else the routed version. */
    private String quoteVersionOf(ApprovalRequest approval, DecisionVerdict verdict) {
        ApprovalTimelineKind kind = verdict == DecisionVerdict.GRANTED
                ? ApprovalTimelineKind.GRANTED : ApprovalTimelineKind.REJECTED;
        List<ApprovalTimelineEntry> rows = timelineRepository
                .findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(approval.getId());
        Long decided = null;
        if (rows != null) {
            for (ApprovalTimelineEntry row : rows) {
                if (row.getKind() == kind && row.getQuoteVersion() != null) {
                    decided = row.getQuoteVersion();
                }
            }
        }
        if (decided != null) {
            return decided.toString();
        }
        String routed = approval.getQuoteVersion();
        return routed == null || routed.isBlank() ? null : routed.strip();
    }

    private String toJson(DecisionRecordedEvent.Thresholds thresholds) {
        try {
            return objectMapper.writeValueAsString(thresholds);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize decision thresholds", e);
        }
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
