package com.opencrm.approval.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * DRG-310 / BC-20-02. The decision ledger's intake: turns {@code ApprovalGranted} and {@code ApprovalRejected} into
 * {@link DecisionRecord}s via {@link DecisionRecordService}.
 *
 * <p>It consumes the published events rather than being called from the approval transaction, so the ledger reads
 * only the published language and can move to its own BC-20 service later without changing producers. It has its own
 * consumer group (and inbox namespace), separate from {@code approval-routing}'s discount consumer.
 *
 * <p>Idempotent (ADR-018 D6): the {@link KafkaInbox} claim refuses an event this group already processed; the
 * service skips a verdict already recorded for the approval, for records without an {@code eventId}. An unreadable or
 * incomplete payload is not retryable and goes to the topic's DLT (D7).
 *
 * <p>{@code correlationId} is the record's {@code correlationId} header, or its event id when it has none, matching
 * how the outbox correlates an event that starts its own chain. That id is also made current while the record is
 * written, so DecisionRecorded's envelope carries the same correlation as its payload.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DecisionRecordEventConsumer {

    /** Kafka consumer group; also the inbox namespace. */
    public static final String CONSUMER_GROUP = "approval-routing-decision-ledger";

    private final DecisionRecordService decisionRecordService;
    private final ObjectMapper objectMapper;
    private final KafkaInbox inbox;

    @KafkaListener(topics = {KafkaTopics.APPROVAL_GRANTED, KafkaTopics.APPROVAL_REJECTED}, groupId = CONSUMER_GROUP)
    @Transactional
    public void handle(ConsumerRecord<String, String> record) {
        if (!inbox.claim(CONSUMER_GROUP, record)) {
            log.info("Skipping already-processed approval decision event {}", KafkaInbox.eventIdOf(record));
            return;
        }
        String eventId = KafkaInbox.eventIdOf(record);
        String correlation = EventHeaders.value(record, EventHeaders.CORRELATION_ID);
        String correlationId = correlation == null || correlation.isBlank() ? eventId : correlation;

        DecisionRecordService.ApprovalDecision decision = switch (record.topic()) {
            case KafkaTopics.APPROVAL_GRANTED -> {
                ApprovalGrantedEvent event = parse(record.value(), ApprovalGrantedEvent.class);
                requireKeys(event.approvalId(), event.quoteId(), record);
                yield new DecisionRecordService.ApprovalDecision(DecisionVerdict.GRANTED, event.approvalId(),
                        event.quoteId(), event.approverId(), event.comment(), event.decidedAt(),
                        EventContractRegistry.APPROVAL_GRANTED_V1.eventType(), eventId, correlationId);
            }
            case KafkaTopics.APPROVAL_REJECTED -> {
                ApprovalRejected event = parse(record.value(), ApprovalRejected.class);
                requireKeys(event.approvalId(), event.quoteId(), record);
                yield new DecisionRecordService.ApprovalDecision(DecisionVerdict.REJECTED, event.approvalId(),
                        event.quoteId(), event.approverId(), event.comment(), event.rejectedAt(),
                        EventContractRegistry.APPROVAL_REJECTED_V1.eventType(), eventId, correlationId);
            }
            default -> throw new NonRetryableEventException("Decision ledger does not consume " + record.topic());
        };
        // The record interceptor opens no scope for a record with neither header, so open one here with the id the
        // record is persisted under; otherwise the outbox would stamp DecisionRecorded's envelope with a fresh UUID.
        // For a headered record this repeats the interceptor's values, and closing it restores the outer scope.
        try (EventCorrelation.Scope ignored = EventCorrelation.begin(correlationId, eventId)) {
            decisionRecordService.recordApprovalDecision(decision);
        }
    }

    private <T> T parse(String payload, Class<T> type) {
        try {
            T event = payload == null ? null : objectMapper.readValue(payload, type);
            if (event == null) {
                throw new NonRetryableEventException("Empty " + type.getSimpleName() + " payload");
            }
            return event;
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Unreadable " + type.getSimpleName() + " event", e);
        }
    }

    private static void requireKeys(Long approvalId, String quoteId, ConsumerRecord<String, String> record) {
        if (approvalId == null || quoteId == null || quoteId.isBlank()) {
            throw new NonRetryableEventException("Approval decision on " + record.topic()
                    + " lacks approvalId or quoteId: " + KafkaInbox.eventIdOf(record));
        }
    }
}
