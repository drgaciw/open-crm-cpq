package com.opencrm.contract.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxProperties;
import com.opencrm.common.event.OutboxRelayObserver;
import com.opencrm.common.event.OutboxRelayPublisher;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.service.SubscriptionActivationService;
import com.opencrm.contract.service.SubscriptionService;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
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
 * DRG-946 (DoD P07) for SubscriptionActivated v1 (DRG-469). No service consumes {@code cpq.subscription.activated}
 * yet, so this is the AC-3 "no consumer" case: the real outbox relay delivers the same row twice (the first broker
 * acknowledgement never arrives, the at-least-once retry re-sends it), and both deliveries, and every re-read of the
 * row, carry an identical, registry-valid payload under the activation's stable {@code eventId}. Real PostgreSQL
 * with the CAM Flyway schema; the relay is built directly with a mocked {@link KafkaTemplate}, the service's own
 * relay stays disabled.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
@DisplayName("DRG-946: SubscriptionActivated v1 re-delivery yields one identical, registry-valid event (PostgreSQL)")
class SubscriptionActivatedReplayIntegrationTest {

    static final String TOPIC = "cpq.subscription.activated";
    private static final ObjectMapper READER = new ObjectMapper().findAndRegisterModules();

    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired SubscriptionRepository repository;
    @Autowired SubscriptionRatePeriodRepository rates;
    @Autowired SubscriptionService subscriptions;
    @Autowired OutboxEventRepository outboxRepository;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ErpAdapter erp;

    private final List<ProducerRecord<String, String>> deliveries = new ArrayList<>();
    private KafkaTemplate<String, String> kafka;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void cleanOutboxAndBroker() {
        when(erp.syncToErp(any())).thenReturn("ERP-946");
        jdbc.update("DELETE FROM outbox_events");
        deliveries.clear();
        kafka = mock(KafkaTemplate.class);
        // The first send is never acknowledged (the relay times out and keeps the row); later sends are acknowledged.
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(call -> {
            deliveries.add(call.getArgument(0));
            return deliveries.size() == 1
                    ? new CompletableFuture<SendResult<String, String>>()
                    : CompletableFuture.completedFuture(null);
        });
    }

    @Test
    @DisplayName("the same outbox row delivered twice: one row, one eventId, identical registry-valid payloads")
    void redeliveredOutboxRowIsIdenticalAndRegistryValid() throws Exception {
        Subscription pending = pending();
        withLine(pending);
        subscriptions.activate(pending.getId());
        assertThat(rows(pending)).as("one activation writes one row").isEqualTo(1L);
        Map<String, Object> written = row(pending);

        relay(Instant.now()).publishPendingEvents();
        assertThat(deliveries).extracting(record -> record.topic()).as("first delivery is the row under test")
                .containsExactly(TOPIC);
        assertThat(row(pending).get("status")).as("unacknowledged first delivery leaves the row pending")
                .isEqualTo("PENDING");
        relay(Instant.now().plus(Duration.ofHours(1))).publishPendingEvents();

        assertThat(deliveries).as("the row was delivered twice").hasSize(2);
        ProducerRecord<String, String> first = deliveries.get(0);
        ProducerRecord<String, String> second = deliveries.get(1);
        for (ProducerRecord<String, String> delivery : deliveries) {
            assertThat(delivery.topic()).isEqualTo(TOPIC);
            assertThat(delivery.key()).isEqualTo(pending.getSubscriptionNumber());
            assertThat(delivery.value()).isEqualTo(written.get("payload"));
            assertThat(header(delivery, EventHeaders.EVENT_ID)).isEqualTo(String.valueOf(written.get("uuid")))
                    .isEqualTo(SubscriptionActivationService.eventIdFor(pending.getSubscriptionNumber()).toString());
        }
        assertThat(second.value()).isEqualTo(first.value());
        for (String name : List.of(EventHeaders.EVENT_ID, EventHeaders.EVENT_TYPE, EventHeaders.EVENT_VERSION)) {
            assertThat(header(second, name)).as(name).isEqualTo(header(first, name));
        }

        Map<String, Object> reread = row(pending);
        assertThat(rows(pending)).as("re-delivery adds no row").isEqualTo(1L);
        assertThat(reread.get("status")).isEqualTo("PUBLISHED");
        assertThat(reread.get("payload")).as("re-reading the row yields the same payload").isEqualTo(written.get("payload"));
        assertThat(reread.get("uuid")).isEqualTo(written.get("uuid"));
        assertRegistryValid(second, String.valueOf(reread.get("payload")));
        JsonNode payload = READER.readTree(String.valueOf(reread.get("payload")));
        assertThat(payload.get("eventId").asText()).isEqualTo(String.valueOf(reread.get("uuid")));
        assertThat(payload.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(repository.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    private static void assertRegistryValid(ProducerRecord<String, String> delivery, String payload) throws Exception {
        EventContract contract = EventContractRegistry.forTopic(delivery.topic()).orElseThrow();
        assertThat(contract).isSameAs(EventContractRegistry.SUBSCRIPTION_ACTIVATED_V1);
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
                OutboxRelayObserver.NOOP, Clock.fixed(now, ZoneOffset.UTC), "contract-asset-management");
    }

    private static String header(ProducerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private Subscription pending() {
        String identity = UUID.randomUUID().toString();
        return tx().execute(_ -> repository.saveAndFlush(Subscription.builder()
                .subscriptionNumber("SUB-" + identity).tenantId(UUID.randomUUID()).customerId("C-946")
                .quoteId(identity).planName("DRG-946 fixture").startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2027, 12, 31)).status(SubscriptionStatus.PENDING).mrr(new BigDecimal("100"))
                .arr(new BigDecimal("1200")).erpSyncStatus("PENDING").build()));
    }

    /** A future-dated period, so activation applies no ramp step and only the activation row is written. */
    private void withLine(Subscription subscription) {
        LocalDate start = subscription.getStartDate();
        tx().executeWithoutResult(_ -> rates.saveAndFlush(SubscriptionRatePeriod.builder()
                .subscriptionId(subscription.getId()).acceptedLineUuid(UUID.randomUUID().toString()).sequence(1)
                .startDate(start).billingAnchorDate(start).startMonth(1).months(12).quantity(new BigDecimal("10"))
                .netUnitPrice(new BigDecimal("10")).endDate(subscription.getEndDate())
                .effectiveEndDate(subscription.getEndDate()).netMonthly(new BigDecimal("100"))
                .annualRunRate(new BigDecimal("1200")).periodAmount(new BigDecimal("1200")).currencyCode("USD")
                .productType("SAAS_SEAT_NAMED").lineItemType("SAAS_SEAT_NAMED").billingFrequency("MONTHLY")
                .provenance("ACCEPTED_PRICED").build()));
    }

    private Map<String, Object> row(Subscription subscription) {
        return jdbc.queryForMap("SELECT uuid, status, payload FROM outbox_events WHERE aggregate_id=? AND topic=?",
                subscription.getSubscriptionNumber(), TOPIC);
    }

    private long rows(Subscription subscription) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?", Long.class,
                subscription.getSubscriptionNumber(), TOPIC);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }
}
