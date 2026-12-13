package com.opencrm.common.event;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxAcknowledgementRecoveryTest {
    private static final String EVENT_ID = "ef2253d5-6481-4155-9641-1ce955621496";

    @Mock private OutboxEventRepository repository;
    @Mock private KafkaTemplate<String, String> kafka;
    @Mock private PlatformTransactionManager transactions;
    @Mock private TransactionStatus first;
    @Mock private TransactionStatus second;
    @Captor private ArgumentCaptor<ProducerRecord<String, String>> sends;

    @Test
    @SuppressWarnings("unchecked")
    void databaseWriteFailsAfterBrokerAckAndNewLeaseRetainsInboxIdentityAtAnotherOffset() {
        var properties = new OutboxProperties().getRelay();
        properties.setMaxDrainIterations(1);
        var relay = new OutboxRelayPublisher(repository, kafka, new TransactionTemplate(transactions),
                properties, OutboxRelayObserver.NOOP, Clock.systemUTC(), "quote-service");

        // Model a fresh JPA read of the same PENDING row after the failed transaction.
        var original = List.of(pending());
        var reloaded = List.of(pending());
        when(transactions.getTransaction(any())).thenReturn(first, second);
        when(repository.leaseDueBatch(any(), eq(properties.getBatchSize())))
                .thenReturn(original).thenReturn(reloaded);
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(repository.saveAll(any())).thenThrow(new DataAccessResourceFailureException("write failed after ack"))
                .thenReturn(reloaded);

        assertThatThrownBy(relay::publishPendingEvents).isInstanceOf(DataAccessResourceFailureException.class);
        verify(transactions).rollback(first);
        assertThat(original.getFirst().getStatus()).isEqualTo(OutboxStatus.PUBLISHED);

        relay.publishPendingEvents();
        verify(transactions).commit(second);
        assertThat(reloaded.getFirst().getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        verify(kafka, times(2)).send(sends.capture());
        var records = sends.getAllValues();
        assertThat(records).allSatisfy(record -> {
            assertThat(record.topic()).isEqualTo(KafkaTopics.QUOTE_STATUS_ACCEPTED);
            assertThat(record.key()).isEqualTo("quote-7");
            assertThat(record.value()).isEqualTo(original.getFirst().getPayload());
        });
        assertThat(inboxKey(records.getFirst(), 10L)).isEqualTo(EVENT_ID);
        assertThat(inboxKey(records.getLast(), 11L)).isEqualTo(EVENT_ID);
    }

    private static OutboxEvent pending() {
        return OutboxEvent.builder().id(7L).uuid(EVENT_ID).aggregateType("Quote").aggregateId("quote-7")
                .eventType(KafkaTopics.QUOTE_STATUS_ACCEPTED).payload("{\"quoteId\":\"quote-7\",\"totalAmount\":12.34}").build();
    }

    private static String inboxKey(ProducerRecord<String, String> sent, long offset) {
        var received = new ConsumerRecord<>(sent.topic(), 0, offset, sent.key(), sent.value());
        sent.headers().forEach(received.headers()::add);
        return KafkaInbox.eventIdOf(received);
    }
}
