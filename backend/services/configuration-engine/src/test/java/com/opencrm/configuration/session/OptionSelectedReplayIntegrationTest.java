package com.opencrm.configuration.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxProperties;
import com.opencrm.common.event.OutboxRelayObserver;
import com.opencrm.common.event.OutboxRelayPublisher;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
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

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-946 (DoD P07) for OptionSelected v1 (DRG-425). No service consumes {@code cpq.configuration.option.selected}
 * yet, so this is the AC-3 "no consumer" case: the real outbox relay delivers the same row twice (the first broker
 * acknowledgement never arrives, the at-least-once retry re-sends it), and both deliveries, and every re-read of the
 * row, carry an identical, registry-valid payload. The payload has no {@code eventId} field, so the envelope
 * {@code eventId} header (the row uuid) is the only dedupe key a future consumer has; it must not change between
 * deliveries. Real PostgreSQL with the configuration-engine Flyway schema; the relay is built directly with a mocked
 * {@link KafkaTemplate}, product-service rules are a mock.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = OptionSelectedReplayIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.profiles.active=test",
                "opencrm.security.mode=dev",
                "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false",
                "spring.kafka.listener.auto-startup=false",
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.datasource.hikari.maximum-pool-size=4",
                // Mirrors application.yml; the Surefire system property would otherwise drop the Event Hubs Kafka exclude.
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
@DisplayName("DRG-946: OptionSelected v1 re-delivery yields one identical, registry-valid event (PostgreSQL)")
class OptionSelectedReplayIntegrationTest {

    static final String TOPIC = "cpq.configuration.option.selected";
    private static final ObjectMapper READER = new ObjectMapper().findAndRegisterModules();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=configuration");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = {ConfigurationSession.class, OutboxEvent.class})
    @EnableJpaRepositories(basePackageClasses = {ConfigurationSessionRepository.class, OutboxEventRepository.class})
    @Import({ConfigurationSessionService.class, ConstraintSolver.class, ConfigurationModelCache.class,
            ConfigurationModelCompiler.class, ConfigurationSessionMapperImpl.class, OutboxEventPublisher.class})
    static class App {
        @Bean
        ObjectMapper outboxObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    @Autowired ConfigurationSessionService sessions;
    @Autowired OutboxEventRepository outboxRepository;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ProductConfigurationRuleClient rules;
    @MockitoBean com.opencrm.configuration.product.ProductOwnershipClient productOwnership;

    private final List<ProducerRecord<String, String>> deliveries = new ArrayList<>();
    private KafkaTemplate<String, String> kafka;

    /** DRG-950: the {id} routes are tenant- and owner-scoped, so the owner signs in, in a tenant. */
    private String owner;

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void cleanOutboxAndBroker() {
        owner = TestCallers.signInUserInTenant("user-946", "tenant-a", null, "CPQ.User");
        when(rules.getRulesForProduct(10L)).thenReturn(List.of(rule(1L, 10L, 30L)));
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
        Long id = sessions.create("10", owner).getId();
        String sessionId = String.valueOf(id);
        // Starting the session writes a ConfigurationSessionStarted row on the same aggregate; the relay leases only
        // the oldest unpublished row per aggregate, so drop it to make OptionSelected the row under test.
        jdbc.update("DELETE FROM outbox_events");
        sessions.addSelection(id, "addon", "30");
        sessions.addSelection(id, "addon", "30");
        assertThat(rows(sessionId)).as("an unchanged selection writes no second row").isEqualTo(1L);
        Map<String, Object> written = row(sessionId);

        relay(Instant.now()).publishPendingEvents();
        assertThat(deliveries).extracting(record -> record.topic()).as("first delivery is the row under test")
                .containsExactly(TOPIC);
        assertThat(row(sessionId).get("status")).as("unacknowledged first delivery leaves the row pending")
                .isEqualTo("PENDING");
        relay(Instant.now().plus(Duration.ofHours(1))).publishPendingEvents();

        assertThat(deliveries).as("the row was delivered twice").hasSize(2);
        ProducerRecord<String, String> first = deliveries.get(0);
        ProducerRecord<String, String> second = deliveries.get(1);
        for (ProducerRecord<String, String> delivery : deliveries) {
            assertThat(delivery.topic()).isEqualTo(TOPIC);
            assertThat(delivery.key()).isEqualTo(sessionId);
            assertThat(delivery.value()).isEqualTo(written.get("payload"));
            assertThat(header(delivery, EventHeaders.EVENT_ID)).as("the envelope eventId is the row uuid")
                    .isEqualTo(String.valueOf(written.get("uuid")));
        }
        assertThat(second.value()).isEqualTo(first.value());
        for (String name : List.of(EventHeaders.EVENT_ID, EventHeaders.EVENT_TYPE, EventHeaders.EVENT_VERSION)) {
            assertThat(header(second, name)).as(name).isEqualTo(header(first, name));
        }

        Map<String, Object> reread = row(sessionId);
        assertThat(rows(sessionId)).as("re-delivery adds no row").isEqualTo(1L);
        assertThat(reread.get("status")).isEqualTo("PUBLISHED");
        assertThat(reread.get("payload")).as("re-reading the row yields the same payload").isEqualTo(written.get("payload"));
        assertThat(reread.get("uuid")).isEqualTo(written.get("uuid"));
        assertRegistryValid(second, String.valueOf(reread.get("payload")));
        JsonNode payload = READER.readTree(String.valueOf(reread.get("payload")));
        assertThat(payload.get("sessionId").asText()).isEqualTo(sessionId);
        assertThat(payload.get("action").asText()).isEqualTo("SELECTED");
        assertThat(payload.get("optionValue").asText()).isEqualTo("30");
    }

    private static void assertRegistryValid(ProducerRecord<String, String> delivery, String payload) throws Exception {
        EventContract contract = EventContractRegistry.forTopic(delivery.topic()).orElseThrow();
        assertThat(contract).isSameAs(EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1);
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
                OutboxRelayObserver.NOOP, Clock.fixed(now, ZoneOffset.UTC), "configuration-engine");
    }

    private static String header(ProducerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private Map<String, Object> row(String sessionId) {
        return jdbc.queryForMap("SELECT uuid, status, payload FROM outbox_events WHERE aggregate_id=? AND topic=?",
                sessionId, TOPIC);
    }

    private long rows(String sessionId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?",
                Long.class, sessionId, TOPIC);
    }

    private static ProductConfigurationRuleDto rule(Long id, Long source, Long target) {
        return ProductConfigurationRuleDto.builder()
                .id(id).ruleType("RECOMMENDS").sourceProductId(source).targetProductId(target).build();
    }
}
