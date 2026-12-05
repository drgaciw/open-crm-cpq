package com.opencrm.approval.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalTimelineEntry;
import com.opencrm.approval.domain.ApprovalTimelineKind;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.ApprovalTimelineRepository;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DecisionRecordedEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-310 / BC-20-02. RecordDecision from ApprovalGranted and ApprovalRejected: a DecisionRecord with approver,
 * verdict, thresholds and quote version is persisted, linked to the quote by correlation id, and DecisionRecorded is
 * written to the outbox in the same transaction.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DecisionRecordEventConsumer (DRG-310 RecordDecision)")
class DecisionRecordEventConsumerTest {

    private static final Instant DECIDED_AT = Instant.parse("2026-12-05T10:15:30Z");
    private static final String EVENT_ID = "0b6f1c1e-3d0a-4f4e-9a52-6b0f6c1d2e3f";
    private static final String CORRELATION_ID = "quote-Q-1-saga-7";

    @Mock
    private DecisionRecordRepository decisionRecordRepository;

    @Mock
    private ApprovalRequestRepository approvalRequestRepository;

    @Mock
    private ApprovalTimelineRepository timelineRepository;

    @Mock
    private OutboxEventPublisher outboxEventPublisher;

    @Mock
    private KafkaInbox inbox;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private DecisionRecordEventConsumer consumer;

    @BeforeEach
    void setUp() {
        DecisionRecordService service = new DecisionRecordService(decisionRecordRepository, approvalRequestRepository,
                timelineRepository, outboxEventPublisher, objectMapper);
        consumer = new DecisionRecordEventConsumer(service, objectMapper, inbox);
        when(inbox.claim(eq(DecisionRecordEventConsumer.CONSUMER_GROUP), any())).thenReturn(true);
        when(approvalRequestRepository.findById(42L)).thenReturn(Optional.of(approval()));
        when(timelineRepository.findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(42L))
                .thenReturn(List.of());
        when(decisionRecordRepository.save(any(DecisionRecord.class))).thenAnswer(call -> {
            DecisionRecord saved = call.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(900L);
            }
            return saved;
        });
    }

    private static ApprovalRequest approval() {
        ApprovalRequest request = ApprovalRequest.builder()
                .quoteId("Q-1")
                .tenantId("tenant-a")
                .lineId("L-1")
                .approvalType(ApprovalType.DISCOUNT)
                .status(ApprovalStatus.APPROVED)
                .requestedDiscount(new BigDecimal("18.50"))
                .marginDelta(new BigDecimal("22.0000"))
                .currencyCode("USD")
                .approvalTier("DEAL_DESK")
                .breachTypes("DISCOUNT,MARGIN")
                .matrixId(5L)
                .matrixVersion(3)
                .routingStep(1)
                .quoteVersion("7")
                .requesterId("user:rep-1")
                .approverId("user:approver-9")
                .build();
        request.setId(42L);
        return request;
    }

    private static ConsumerRecord<String, String> record(String topic, String payload, String eventId,
                                                         String correlationId) {
        ConsumerRecord<String, String> record = new ConsumerRecord<>(topic, 0, 11L, "Q-1", payload);
        if (eventId != null) {
            record.headers().add(EventHeaders.EVENT_ID, eventId.getBytes(StandardCharsets.UTF_8));
        }
        if (correlationId != null) {
            record.headers().add(EventHeaders.CORRELATION_ID, correlationId.getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }

    private static ConsumerRecord<String, String> granted(String eventId, String correlationId) {
        return record(KafkaTopics.APPROVAL_GRANTED, """
                {"approvalId":42,"quoteId":"Q-1","approverId":"user:approver-9","approvalTier":"DEAL_DESK",\
                "comment":"Strategic logo, margin acceptable","decidedAt":"2026-12-05T10:15:30Z"}""",
                eventId, correlationId);
    }

    private static ConsumerRecord<String, String> rejected() {
        return record(KafkaTopics.APPROVAL_REJECTED, """
                {"approvalId":42,"quoteId":"Q-1","approverId":"user:approver-9","approvalTier":"DEAL_DESK",\
                "comment":"Discount too deep","rejectedAt":"2026-12-05T10:15:30Z"}""",
                EVENT_ID, CORRELATION_ID);
    }

    private DecisionRecord persisted() {
        ArgumentCaptor<DecisionRecord> captor = ArgumentCaptor.forClass(DecisionRecord.class);
        verify(decisionRecordRepository).save(captor.capture());
        return captor.getValue();
    }

    private DecisionRecordedEvent emitted() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxEventPublisher).publish(eq("DecisionRecord"), eq("Q-1"),
                eq(EventContractRegistry.DECISION_RECORDED_V1), payload.capture());
        assertThat(payload.getValue()).isInstanceOf(DecisionRecordedEvent.class);
        return (DecisionRecordedEvent) payload.getValue();
    }

    @Test
    @DisplayName("AC1: ApprovalGranted persists approver, verdict, thresholds and quote version")
    void approvalGrantedPersistsDecisionRecord() throws Exception {
        consumer.handle(granted(EVENT_ID, CORRELATION_ID));

        DecisionRecord record = persisted();
        assertThat(record.getDecisionType()).isEqualTo(DecisionType.APPROVAL);
        assertThat(record.getVerdict()).isEqualTo(DecisionVerdict.GRANTED);
        assertThat(record.getApproverId()).isEqualTo("user:approver-9");
        assertThat(record.getQuoteId()).isEqualTo("Q-1");
        assertThat(record.getQuoteVersion()).isEqualTo("7");
        assertThat(record.getTenantId()).isEqualTo("tenant-a");
        assertThat(record.getApprovalRequestId()).isEqualTo(42L);
        assertThat(record.getRationale()).isEqualTo("Strategic logo, margin acceptable");
        assertThat(record.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(record.getSourceEventType()).isEqualTo("ApprovalGranted");
        assertThat(record.getSourceEventId()).isEqualTo(EVENT_ID);
        assertThat(record.getDecisionId()).isNotBlank();

        JsonNode thresholds = objectMapper.readTree(record.getThresholds());
        assertThat(thresholds.path("approvalTier").asText()).isEqualTo("DEAL_DESK");
        assertThat(thresholds.path("approvalType").asText()).isEqualTo("DISCOUNT");
        assertThat(thresholds.path("requestedDiscount").asText()).isEqualTo("18.50");
        assertThat(thresholds.path("marginDelta").asText()).isEqualTo("22.0000");
        assertThat(thresholds.path("currencyCode").asText()).isEqualTo("USD");
        assertThat(thresholds.path("breachTypes").asText()).isEqualTo("DISCOUNT,MARGIN");
        assertThat(thresholds.path("matrixId").asLong()).isEqualTo(5L);
        assertThat(thresholds.path("matrixVersion").asInt()).isEqualTo(3);
        assertThat(thresholds.path("routingStep").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("AC2: DecisionRecorded is written to the outbox with the record's fields")
    void decisionRecordedIsEmitted() {
        consumer.handle(granted(EVENT_ID, CORRELATION_ID));

        DecisionRecord record = persisted();
        DecisionRecordedEvent event = emitted();
        assertThat(event.decisionId()).isEqualTo(record.getDecisionId());
        assertThat(event.decisionType()).isEqualTo("APPROVAL");
        assertThat(event.verdict()).isEqualTo("GRANTED");
        assertThat(event.quoteId()).isEqualTo("Q-1");
        assertThat(event.quoteVersion()).isEqualTo("7");
        assertThat(event.tenantId()).isEqualTo("tenant-a");
        assertThat(event.approvalRequestId()).isEqualTo(42L);
        assertThat(event.approverId()).isEqualTo("user:approver-9");
        assertThat(event.rationale()).isEqualTo("Strategic logo, margin acceptable");
        assertThat(event.correlationId()).isEqualTo(CORRELATION_ID);
        assertThat(event.sourceEventType()).isEqualTo("ApprovalGranted");
        assertThat(event.sourceEventId()).isEqualTo(EVENT_ID);
        assertThat(event.decidedAt()).isEqualTo(DECIDED_AT);
        assertThat(event.thresholds()).isNotNull();
        assertThat(event.thresholds().approvalTier()).isEqualTo("DEAL_DESK");
        assertThat(event.thresholds().requestedDiscount()).isEqualTo("18.50");
        assertThat(event.thresholds().marginDelta()).isEqualTo("22.0000");
    }

    @Test
    @DisplayName("AC3: the record carries the event's correlation id and the quote id")
    void recordIsLinkedByCorrelationId() {
        consumer.handle(granted(EVENT_ID, CORRELATION_ID));

        DecisionRecord record = persisted();
        assertThat(record.getCorrelationId()).isEqualTo(CORRELATION_ID);
        assertThat(record.getQuoteId()).isEqualTo("Q-1");
    }

    @Test
    @DisplayName("AC3: a record without a correlationId header is correlated by its eventId, as the outbox does")
    void correlationFallsBackToEventId() {
        consumer.handle(granted(EVENT_ID, null));

        assertThat(persisted().getCorrelationId()).isEqualTo(EVENT_ID);
    }

    @Test
    @DisplayName("AC3: a record with neither header publishes DecisionRecorded under the correlation id it persisted")
    void legacyRecordPublishesUnderPersistedCorrelation() {
        AtomicReference<EventCorrelation.Context> atPublish = new AtomicReference<>();
        doAnswer(call -> {
            atPublish.set(EventCorrelation.current().orElse(null));
            return null;
        }).when(outboxEventPublisher).publish(anyString(), anyString(), any(), any());

        consumer.handle(granted(null, null));

        String persistedCorrelation = persisted().getCorrelationId();
        assertThat(atPublish.get()).as("correlation scope while the outbox row is written").isNotNull();
        assertThat(atPublish.get().correlationId()).isEqualTo(persistedCorrelation);
        assertThat(emitted().correlationId()).isEqualTo(persistedCorrelation);
        assertThat(EventCorrelation.current()).as("scope closed after the record").isEmpty();
    }

    @Test
    @DisplayName("the quote version the decider acted on (timeline row) wins over the request's routed version")
    void quoteVersionFromDecisionTimelineRow() {
        ApprovalTimelineEntry comment = ApprovalTimelineEntry.builder()
                .approvalRequestId(42L).quoteId("Q-1").quoteVersion(6L).kind(ApprovalTimelineKind.COMMENT)
                .occurredAt(DECIDED_AT.minusSeconds(60)).build();
        ApprovalTimelineEntry grant = ApprovalTimelineEntry.builder()
                .approvalRequestId(42L).quoteId("Q-1").quoteVersion(8L).kind(ApprovalTimelineKind.GRANTED)
                .occurredAt(DECIDED_AT).build();
        when(timelineRepository.findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(42L))
                .thenReturn(List.of(comment, grant));

        consumer.handle(granted(EVENT_ID, CORRELATION_ID));

        assertThat(persisted().getQuoteVersion()).isEqualTo("8");
    }

    @Test
    @DisplayName("ApprovalRejected records a REJECTED verdict with the approver's reason")
    void approvalRejectedPersistsRejectedVerdict() {
        consumer.handle(rejected());

        DecisionRecord record = persisted();
        assertThat(record.getVerdict()).isEqualTo(DecisionVerdict.REJECTED);
        assertThat(record.getApproverId()).isEqualTo("user:approver-9");
        assertThat(record.getRationale()).isEqualTo("Discount too deep");
        assertThat(record.getSourceEventType()).isEqualTo("ApprovalRejected");
        assertThat(record.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(emitted().verdict()).isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("ADR-018 D6: an event the inbox already claimed records and emits nothing")
    void redeliveryIsSkipped() {
        when(inbox.claim(eq(DecisionRecordEventConsumer.CONSUMER_GROUP), any())).thenReturn(false);

        consumer.handle(granted(EVENT_ID, CORRELATION_ID));

        verify(decisionRecordRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("natural-key backstop: a second record for the same approval and verdict is skipped")
    void duplicateDecisionWithoutEventIdIsSkipped() {
        when(decisionRecordRepository.existsByApprovalRequestIdAndVerdict(42L, DecisionVerdict.GRANTED))
                .thenReturn(true);

        consumer.handle(granted(null, null));

        verify(decisionRecordRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("an unreadable payload is not retryable (straight to the DLT)")
    void unreadablePayloadIsNotRetryable() {
        assertThatThrownBy(() -> consumer.handle(
                record(KafkaTopics.APPROVAL_GRANTED, "{not json", EVENT_ID, CORRELATION_ID)))
                .isInstanceOf(NonRetryableEventException.class);
        verify(decisionRecordRepository, never()).save(any());
    }

    @Test
    @DisplayName("an event without approvalId or quoteId is not retryable")
    void incompleteEventIsNotRetryable() {
        assertThatThrownBy(() -> consumer.handle(record(KafkaTopics.APPROVAL_GRANTED,
                "{\"quoteId\":\"Q-1\",\"approverId\":\"user:approver-9\"}", EVENT_ID, CORRELATION_ID)))
                .isInstanceOf(NonRetryableEventException.class);
        verify(decisionRecordRepository, never()).save(any());
    }

    @Test
    @DisplayName("an approval this schema does not hold is dead-lettered, not recorded without thresholds")
    void unknownApprovalIsNotRetryable() {
        when(approvalRequestRepository.findById(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> consumer.handle(granted(EVENT_ID, CORRELATION_ID)))
                .isInstanceOf(NonRetryableEventException.class);
        verify(decisionRecordRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publish(anyString(), anyString(), any(), any());
    }
}
