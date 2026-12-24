package com.opencrm.quote.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxRelayObserver;
import com.opencrm.common.event.OutboxRelayPublisher;
import com.opencrm.common.event.OutboxStatus;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.quote.QuoteServiceApplication;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.filter.annotation.TypeExcludeFilters;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * ADR-018 D1 end-to-end (producer side): an outbox row written in quote-service's own transaction is relayed to
 * Kafka by the auto-configured {@link OutboxRelayPublisher} and then marked published.
 *
 * <p>The full quote-service context runs against Testcontainers PostgreSQL (real Flyway migrations, including
 * {@code outbox_events}) and a real Kafka broker ({@code apache/kafka}), with {@code opencrm.outbox.relay.enabled=true}.
 */
@Tag("integration")
@Testcontainers
@Import(OutboxRelayKafkaIntegrationTest.FailOnceAfterAck.class)
@ActiveProfiles("test")
@TypeExcludeFilters(ExcludeSecurityManagementPortAppFilter.class)
@SpringBootTest(
        classes = QuoteServiceApplication.class,
        properties = {
            "opencrm.outbox.relay.enabled=true",
            // Mirrors application.yml; the Surefire system property would otherwise drop the Event Hubs Kafka exclude.
            "spring.autoconfigure.exclude="
                    + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
@DisplayName("ADR-018 D1: quote-service outbox → Kafka (Testcontainers)")
// Close the context after this class: its scheduled relay would otherwise keep leasing rows in the shared test
// database (and retrying a stopped broker) while later integration tests run.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxRelayKafkaIntegrationTest {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxEventPublisher publisher;
    @Autowired OutboxEventRepository repository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired FailOnceAfterAck failure;

    // The observer runs inside the lease transaction, after Kafka acknowledges the record.
    @TestConfiguration(proxyBeanMethods = false)
    @Primary
    static class FailOnceAfterAck implements OutboxRelayObserver {
        private volatile String armedId;

        @Override
        public void published(OutboxEvent event) {
            if (event.getUuid().equals(armedId)) {
                armedId = null;
                throw new IllegalStateException("Simulated crash after Kafka acknowledgment");
            }
        }
    }

    @Test
    void rolledBackCommandLeavesNoOutboxRow() {
        String aggregateId = "it-" + UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            publisher.publish("Quote", aggregateId, EventContractRegistry.QUOTE_ACCEPTED_V1, acceptedEvent(aggregateId));
            repository.flush();
            assertThat(repository.findUnpublishedEvents()).anyMatch(e -> aggregateId.equals(e.getAggregateId()));
            tx.setRollbackOnly();
        });
        assertThat(repository.findAll()).noneMatch(e -> aggregateId.equals(e.getAggregateId()));
    }

    @Test
    void redeliveryAfterLeaseRollbackPreservesEventId() {
        String aggregateId = "it-" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        failure.armedId = eventId.toString();
        new TransactionTemplate(transactionManager).executeWithoutResult(_ -> publisher.publish(
                "Quote", aggregateId, EventContractRegistry.QUOTE_ACCEPTED_V1, acceptedEvent(aggregateId), eventId));

        var records = awaitRecords(KafkaTopics.QUOTE_STATUS_ACCEPTED, aggregateId, 2, Duration.ofSeconds(60));
        assertThat(failure.armedId).isNull();
        assertThat(records).allSatisfy(record ->
                assertThat(header(record, EventHeaders.EVENT_ID)).isEqualTo(eventId.toString()));
        assertThat(records.getLast().partition()).isEqualTo(records.getFirst().partition());
        assertThat(records.getLast().offset()).isGreaterThan(records.getFirst().offset());
        assertThat(records.getLast().value()).isEqualTo(records.getFirst().value());
        awaitPublished(aggregateId);
        assertThat(repository.findAll()).filteredOn(row -> aggregateId.equals(row.getAggregateId()))
                .singleElement().satisfies(row -> {
                    assertThat(row.getUuid()).isEqualTo(eventId.toString());
                    assertThat(row.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
                });
    }

    @Test
    @DisplayName("committed outbox row reaches its Kafka topic and is marked published")
    void committedOutboxRowIsRelayedToKafka() {
        String aggregateId = "it-" + UUID.randomUUID();
        String topic = KafkaTopics.QUOTE_STATUS_ACCEPTED;

        new TransactionTemplate(transactionManager).executeWithoutResult(_ ->
                publisher.publish("Quote", aggregateId, EventContractRegistry.QUOTE_ACCEPTED_V1, acceptedEvent(aggregateId)));

        ConsumerRecord<String, String> record = awaitRecords(topic, aggregateId, 1, Duration.ofSeconds(60)).getFirst();
        assertThat(record.value()).contains(aggregateId).contains("USD");

        // ADR-018 D4: the envelope headers the relay writes. eventId is the outbox row UUID, the consumer dedupe key (D6).
        String eventId = header(record, EventHeaders.EVENT_ID);
        assertThat(repository.findAll()).anySatisfy(row -> {
            assertThat(row.getAggregateId()).isEqualTo(aggregateId);
            assertThat(row.getUuid()).isEqualTo(eventId);
        });
        assertThat(header(record, EventHeaders.PRODUCER)).isEqualTo("quote-service");
        assertThat(header(record, EventHeaders.OCCURRED_AT)).isNotBlank();
        // ADR-018 D4: the rest of the envelope. No correlation scope and no security context here, so the event starts
        // its own chain and is attributed to the service.
        assertThat(header(record, EventHeaders.EVENT_TYPE)).isEqualTo("QuoteAccepted");
        assertThat(header(record, EventHeaders.EVENT_VERSION)).isEqualTo("1");
        assertThat(header(record, EventHeaders.CORRELATION_ID)).isEqualTo(eventId);
        assertThat(header(record, EventHeaders.CAUSATION_ID)).isNull();
        assertThat(header(record, EventHeaders.ACTOR)).isEqualTo("service:quote-service");
        assertThat(repository.findAll()).anySatisfy(row -> {
            assertThat(row.getAggregateId()).isEqualTo(aggregateId);
            assertThat(row.getTopic()).isEqualTo(topic);
            assertThat(row.getEventVersion()).isEqualTo(1);
        });

        awaitPublished(aggregateId);
    }

    // Test-only receipt, not a quote mutation or gateway trace. No business consumers on this broker.
    @Test
    void committedReceiptMatchesCorrelatedRegisteredKafkaPayload() throws Exception {
        String commandId = UUID.randomUUID().toString();
        try (var scope = EventCorrelation.begin(commandId, null)) {
            verifyReceipt(commitReceipt(commandId));
        }
    }

    private record Receipt(String commandId, String aggregateId, UUID eventId) {}

    // Only the local runner supplies the rendezvous directory. The HTTP adapter is not a production endpoint.
    @Test
    @EnabledIfEnvironmentVariable(named = "BC00_RUN_DIR", matches = ".+")
    void gatewayNoopReachesKafka() throws Exception {
        var committed = new CompletableFuture<Receipt>();
        var claimed = new AtomicBoolean();
        String path = "/api/v1/quotes/bc00-noop";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            try (exchange) {
                String id = exchange.getRequestHeaders().getFirst(CorrelationIdFilter.HEADER);
                if (!"POST".equals(exchange.getRequestMethod()) || !path.equals(exchange.getRequestURI().getPath())
                        || id == null || !claimed.compareAndSet(false, true)) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                var request = new MockHttpServletRequest("POST", path);
                request.addHeader(CorrelationIdFilter.HEADER, id);
                var response = new MockHttpServletResponse();
                new CorrelationIdFilter().doFilter(request, response, (req, res) ->
                        committed.complete(commitReceipt(CorrelationIdFilter.resolvedId(request))));
                exchange.getResponseHeaders().set(CorrelationIdFilter.HEADER, response.getHeader(CorrelationIdFilter.HEADER));
                exchange.sendResponseHeaders(201, -1);
            } catch (Exception failure) {
                committed.completeExceptionally(failure);
            }
        });
        server.start();
        try {
            Path dir = Path.of(System.getenv("BC00_RUN_DIR"));
            Files.writeString(dir.resolve("pending"), Integer.toString(server.getAddress().getPort()));
            Files.move(dir.resolve("pending"), dir.resolve("port"));
            Receipt receipt = committed.get(180, TimeUnit.SECONDS);
            verifyReceipt(receipt);
            System.out.printf("BC00 verified correlation=%s event=%s%n", receipt.commandId(), receipt.eventId());
        } finally {
            server.stop(1);
        }
    }

    private Receipt commitReceipt(String commandId) {
        String aggregateId = "it-" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        jdbc.execute("CREATE TABLE IF NOT EXISTS it_command_receipts (command_id text PRIMARY KEY, event_id uuid NOT NULL)");
        new TransactionTemplate(transactionManager).executeWithoutResult(_ -> {
            jdbc.update("INSERT INTO it_command_receipts (command_id, event_id) VALUES (?, ?)", commandId, eventId);
            publisher.publish("Quote", aggregateId, EventContractRegistry.QUOTE_ACCEPTED_V1,
                    acceptedEvent(aggregateId), eventId);
        });
        return new Receipt(commandId, aggregateId, eventId);
    }

    private void verifyReceipt(Receipt receipt) throws Exception {
        String commandId = receipt.commandId();
        String aggregateId = receipt.aggregateId();
        UUID eventId = receipt.eventId();
        UUID committedId = jdbc.queryForObject("SELECT event_id FROM it_command_receipts WHERE command_id = ?",
                UUID.class, commandId);
        assertThat(committedId).isEqualTo(eventId);
        var record = awaitRecords(KafkaTopics.QUOTE_STATUS_ACCEPTED, aggregateId, 1, Duration.ofSeconds(60)).getFirst();
        var contract = EventContractRegistry.forTopic(record.topic()).orElseThrow();
        assertThat(contract).isEqualTo(EventContractRegistry.QUOTE_ACCEPTED_V1);
        assertThat(header(record, EventHeaders.EVENT_ID)).isEqualTo(committedId.toString());
        assertThat(header(record, EventHeaders.CORRELATION_ID)).isEqualTo(commandId);
        assertThat(header(record, EventHeaders.EVENT_TYPE)).isEqualTo(contract.eventType());
        assertThat(header(record, EventHeaders.EVENT_VERSION)).isEqualTo(Integer.toString(contract.eventVersion()));
        var payload = new ObjectMapper().findAndRegisterModules().readValue(record.value(), contract.payloadClass());
        assertThat(payload).isInstanceOfSatisfying(QuoteAcceptedEvent.class, quote -> {
            assertThat(quote.getQuoteId()).isEqualTo(aggregateId);
            assertThat(quote.getCurrencyCode()).isEqualTo("USD");
        });
        awaitPublished(aggregateId);
        assertThat(repository.findAll()).filteredOn(row -> aggregateId.equals(row.getAggregateId()))
                .singleElement().satisfies(row -> {
                    assertThat(row.getUuid()).isEqualTo(committedId.toString());
                    assertThat(row.getCorrelationId()).isEqualTo(commandId);
                    assertThat(row.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
                });
    }

    private void awaitPublished(String aggregateId) {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)
                && repository.findUnpublishedEvents().stream().anyMatch(e -> aggregateId.equals(e.getAggregateId()))) {
            sleep(500);
        }
        assertThat(repository.findUnpublishedEvents())
                .as("relay marks the row published after sending")
                .noneMatch(e -> aggregateId.equals(e.getAggregateId()));
    }

    private static List<ConsumerRecord<String, String>> awaitRecords(
            String topic, String key, int count, Duration timeout) {
        List<ConsumerRecord<String, String>> matches = new ArrayList<>();
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plus(timeout);
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        matches.add(record);
                        if (matches.size() == count) {
                            return matches;
                        }
                    }
                }
            }
        }
        throw new AssertionError("received " + matches.size() + " of " + count + " records with key " + key + " on " + topic + " within " + timeout);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static QuoteAcceptedEvent acceptedEvent(String quoteId) {
        QuoteAcceptedEvent event = new QuoteAcceptedEvent();
        event.setQuoteId(quoteId);
        event.setCurrencyCode("USD");
        return event;
    }
}
