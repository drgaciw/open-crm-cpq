package com.opencrm.quote.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxProperties;
import com.opencrm.common.event.OutboxRelayObserver;
import com.opencrm.common.event.OutboxRelayPublisher;
import com.opencrm.quote.QuoteServiceApplication;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteExpiryJob;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.filter.annotation.TypeExcludeFilters;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-946 (DoD P07) for QuoteExpired v1 (DRG-451). No service consumes {@code cpq.quote.expired} yet, so this is
 * the AC-3 "no consumer" case: the real outbox relay delivers the same row twice (the first broker acknowledgement
 * never arrives, the at-least-once retry re-sends it), and both deliveries, and every re-read of the row, carry an
 * identical, registry-valid payload under one {@code eventId}. Real PostgreSQL and the quote Flyway schema; the
 * relay is built directly with a mocked {@link KafkaTemplate}, the service's own relay stays disabled.
 */
@Tag("integration")
@ActiveProfiles("test")
@TypeExcludeFilters(ExcludeSecurityManagementPortAppFilter.class)
@SpringBootTest(
        classes = QuoteServiceApplication.class,
        properties = {
            // Mirrors application.yml; the Surefire system property would otherwise drop the Event Hubs Kafka exclude.
            "spring.autoconfigure.exclude="
                    + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration",
            "opencrm.quote.expiry.enabled=false",
            "opencrm.outbox.relay.enabled=false"
        })
@DisplayName("DRG-946: QuoteExpired v1 re-delivery yields one identical, registry-valid event (PostgreSQL)")
class QuoteExpiredReplayIntegrationTest {

    private static final String TOPIC = "cpq.quote.expired";
    private static final ObjectMapper READER = new ObjectMapper().findAndRegisterModules();

    @Autowired QuoteRepository quotes;
    @Autowired QuoteExpiryJob expiryJob;
    @Autowired OutboxEventRepository outboxRepository;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;

    private final List<ProducerRecord<String, String>> deliveries = new ArrayList<>();
    private KafkaTemplate<String, String> kafka;
    private String targetKey;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void cleanOutboxAndBroker() {
        jdbc.update("DELETE FROM outbox_events");
        deliveries.clear();
        kafka = mock(KafkaTemplate.class);
        // The schema is shared with other quote-service tests, and the expiry sweep is global: it can also expire
        // their leftover quotes. Only the aggregate under test is recorded; its first send is never acknowledged
        // (the relay times out and keeps the row), and every other send is acknowledged.
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(call -> {
            ProducerRecord<String, String> record = call.getArgument(0);
            if (!record.key().equals(targetKey)) {
                return CompletableFuture.completedFuture(null);
            }
            deliveries.add(record);
            return deliveries.size() == 1
                    ? new CompletableFuture<SendResult<String, String>>()
                    : CompletableFuture.completedFuture(null);
        });
    }

    @Test
    @DisplayName("the same outbox row delivered twice: one row, one eventId, identical registry-valid payloads")
    void redeliveredOutboxRowIsIdenticalAndRegistryValid() throws Exception {
        Quote due = quote(LocalDate.now(ZoneOffset.UTC).minusDays(1));
        targetKey = due.getQuoteNumber();
        expiryJob.runOnce();
        expiryJob.runOnce();
        assertThat(rows(due)).as("the producer writes one row for one expiry").isEqualTo(1L);
        Map<String, Object> written = row(due);

        relay(Instant.now()).publishPendingEvents();
        assertThat(deliveries).extracting(producerRecord -> producerRecord.topic()).as("first delivery is the row under test")
                .containsExactly(TOPIC);
        assertThat(row(due).get("status")).as("unacknowledged first delivery leaves the row pending")
                .isEqualTo("PENDING");
        relay(Instant.now().plus(Duration.ofHours(1))).publishPendingEvents();

        assertThat(deliveries).as("the row was delivered twice").hasSize(2);
        ProducerRecord<String, String> first = deliveries.get(0);
        ProducerRecord<String, String> second = deliveries.get(1);
        for (ProducerRecord<String, String> delivery : deliveries) {
            assertThat(delivery.topic()).isEqualTo(TOPIC);
            assertThat(delivery.key()).isEqualTo(due.getQuoteNumber());
            assertThat(delivery.value()).isEqualTo(written.get("payload"));
            assertThat(header(delivery, EventHeaders.EVENT_ID)).isEqualTo(String.valueOf(written.get("uuid")))
                    .isEqualTo(QuoteService.expiredEventIdFor(due.getUuid()).toString());
        }
        assertThat(second.value()).isEqualTo(first.value());
        for (String name : List.of(EventHeaders.EVENT_ID, EventHeaders.EVENT_TYPE, EventHeaders.EVENT_VERSION)) {
            assertThat(header(second, name)).as(name).isEqualTo(header(first, name));
        }

        Map<String, Object> reread = row(due);
        assertThat(rows(due)).as("re-delivery adds no row").isEqualTo(1L);
        assertThat(reread.get("status")).isEqualTo("PUBLISHED");
        assertThat(reread.get("payload")).as("re-reading the row yields the same payload").isEqualTo(written.get("payload"));
        assertThat(reread.get("uuid")).isEqualTo(written.get("uuid"));
        assertRegistryValid(second, String.valueOf(reread.get("payload")));
        JsonNode payload = READER.readTree(String.valueOf(reread.get("payload")));
        assertThat(payload.get("eventId").asText()).isEqualTo(String.valueOf(reread.get("uuid")));
        assertThat(payload.get("quoteNumber").asText()).isEqualTo(due.getQuoteNumber());
    }

    private static void assertRegistryValid(ProducerRecord<String, String> delivery, String payload) throws Exception {
        EventContract contract = EventContractRegistry.forTopic(delivery.topic()).orElseThrow();
        assertThat(contract).isSameAs(EventContractRegistry.QUOTE_EXPIRED_V1);
        assertThat(contract.isPublished()).isTrue();
        assertThat(header(delivery, EventHeaders.EVENT_TYPE)).isEqualTo(contract.eventType());
        assertThat(header(delivery, EventHeaders.EVENT_VERSION)).isEqualTo(String.valueOf(contract.eventVersion()));
        JsonNode tree = READER.readTree(payload);
        assertThat(tree.get("eventType").asText()).isEqualTo(contract.eventType());
        assertThat(tree.get("eventVersion").asInt()).isEqualTo(contract.eventVersion());
        JsonNode back = READER.valueToTree(READER.readValue(payload, contract.payloadClass()));
        tree.fieldNames().forEachRemaining(field -> assertThat(back.has(field))
                .as("v1 payload class keeps field %s", field).isTrue());
    }

    private OutboxRelayPublisher relay(Instant now) {
        OutboxProperties.Relay settings = new OutboxProperties().getRelay();
        settings.setAckTimeout(Duration.ofMillis(500));
        return new OutboxRelayPublisher(outboxRepository, kafka, new TransactionTemplate(transactions), settings,
                OutboxRelayObserver.NOOP, Clock.fixed(now, ZoneOffset.UTC), "quote-service");
    }

    private static String header(ProducerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private Quote quote(LocalDate validUntil) {
        String identity = UUID.randomUUID().toString().substring(0, 8);
        return new TransactionTemplate(transactions).execute(_ -> quotes.saveAndFlush(Quote.builder()
                .quoteNumber("Q-946-" + identity)
                .name("DRG-946 fixture")
                .customerExternalId("CUST-946")
                .tenantId("tenant-a")
                .currency("USD")
                .durationInMonths(12)
                .status(QuoteStatus.SENT)
                .validUntil(validUntil)
                .build()));
    }

    private Map<String, Object> row(Quote quote) {
        return jdbc.queryForMap("SELECT uuid, status, payload FROM outbox_events WHERE aggregate_id=? AND topic=?",
                quote.getQuoteNumber(), TOPIC);
    }

    private long rows(Quote quote) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?", Long.class,
                quote.getQuoteNumber(), TOPIC);
    }
}
