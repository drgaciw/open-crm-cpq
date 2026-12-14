package com.opencrm.contract.obligation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxProperties;
import com.opencrm.common.event.OutboxRelayObserver;
import com.opencrm.common.event.OutboxRelayPublisher;
import com.opencrm.common.event.dto.ObligationFulfilledEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-463. Real token chain, Flyway schema and outbox, including the cross-tenant refusals. */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class ObligationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxEventRepository outboxRepository;
    @Autowired PlatformTransactionManager transactions;

    private MockMvc mvc;
    private UUID contractId;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        contractId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contracts (
                    id, tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by, version)
                VALUES (?, ?, ?, ?, 'TERMED', DATE '2026-01-01', DATE '2026-12-31', 'ACTIVE', 0, 'it', 0)
                """, contractId, TENANT_A, "C-463-" + contractId, UUID.randomUUID());
    }

    @Test
    void recordListAndFulfilEmitsObligationFulfilledOnce() throws Exception {
        String obligationId = record();
        mvc.perform(as(TENANT_A, get("/api/v1/contracts/" + contractId + "/obligations")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(obligationId))
                .andExpect(jsonPath("$.data[0].status").value("OPEN"));
        assertThat(outboxRows(obligationId)).isZero();

        mvc.perform(as(TENANT_A, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FULFILLED"));
        mvc.perform(as(TENANT_A, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                .andExpect(status().isConflict());

        assertThat(outboxRows(obligationId)).isEqualTo(1);
        String payload = jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE aggregate_id = ?", String.class, obligationId);
        assertThat((String) JsonPath.read(payload, "$.tenantId")).isEqualTo(TENANT_A.toString());
        assertThat((String) JsonPath.read(payload, "$.contractId")).isEqualTo(contractId.toString());
        assertThat((String) JsonPath.read(payload, "$.fulfilledBy")).isEqualTo(TestTokens.oidOf("am-1"));
        assertThat(jdbc.queryForObject("SELECT topic FROM outbox_events WHERE aggregate_id = ?", String.class,
                obligationId)).isEqualTo("cpq.contract.obligation.fulfilled");
    }

    @Test
    void anotherTenantSeesNotFoundAndChangesNothing() throws Exception {
        String obligationId = record();

        mvc.perform(as(TENANT_B, post("/api/v1/contracts/" + contractId + "/obligations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SLA\",\"title\":\"smuggled\"}")))
                .andExpect(status().isNotFound());
        mvc.perform(as(TENANT_B, get("/api/v1/contracts/" + contractId + "/obligations")))
                .andExpect(status().isNotFound());
        mvc.perform(as(TENANT_B, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                .andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contract_obligations WHERE contract_id = ?",
                Integer.class, contractId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM contract_obligations WHERE id = ?::uuid",
                String.class, obligationId)).isEqualTo("OPEN");
        assertThat(outboxRows(obligationId)).isZero();
    }

    @Test
    void theSchemaAdmitsOnlyTheThreeStatusesAndCoherentFulfilment() {
        insert("BREACHED");
        assertThatThrownBy(() -> insert("CANCELLED")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("FULFILLED")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aTenantInTheBodyIsIgnored() throws Exception {
        mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/obligations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SLA\",\"title\":\"t\",\"status\":\"FULFILLED\",\"tenantId\":\""
                                + TENANT_B + "\"}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        assertThat(jdbc.queryForObject("SELECT tenant_id FROM contract_obligations WHERE contract_id = ?",
                UUID.class, contractId)).isEqualTo(TENANT_A);
    }

    @Test
    void concurrentFulfilmentsYieldOneTransitionAndOneEvent() throws Exception {
        String obligationId = record();
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> fulfil = () -> {
            start.await();
            return mvc.perform(as(TENANT_A, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                    .andReturn().getResponse().getStatus();
        };
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = pool.submit(fulfil);
            Future<Integer> second = pool.submit(fulfil);
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(outboxRows(obligationId)).isEqualTo(1);
    }

    @Test
    void aFailedEventWriteLeavesTheObligationOpen() throws Exception {
        String obligationId = record();
        // The database refuses this obligation's outbox row, after the status update has been flushed.
        jdbc.execute("ALTER TABLE outbox_events ADD CONSTRAINT chk_test_outbox_down CHECK (aggregate_id <> '"
                + obligationId + "') NOT VALID");
        try {
            mvc.perform(as(TENANT_A, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                    .andExpect(status().is5xxServerError());
        } finally {
            jdbc.execute("ALTER TABLE outbox_events DROP CONSTRAINT chk_test_outbox_down");
        }

        assertThat(jdbc.queryForObject("SELECT status FROM contract_obligations WHERE id = ?::uuid",
                String.class, obligationId)).isEqualTo("OPEN");
        assertThat(outboxRows(obligationId)).isZero();
    }

    /** DoD P07. No service consumes the topic yet, so replay means the relay delivering the same row twice. */
    @Test
    @SuppressWarnings("unchecked")
    void aRedeliveredObligationFulfilledRowIsIdenticalAndRegistryValid() throws Exception {
        jdbc.update("DELETE FROM outbox_events");
        String obligationId = record();
        mvc.perform(as(TENANT_A, post("/api/v1/obligations/" + obligationId + ":fulfil")))
                .andExpect(status().isOk());
        List<ProducerRecord<String, String>> deliveries = new ArrayList<>();
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        // The first send is never acknowledged, so the relay keeps the row and sends it again.
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(call -> {
            deliveries.add(call.getArgument(0));
            return deliveries.size() == 1
                    ? new CompletableFuture<SendResult<String, String>>()
                    : CompletableFuture.completedFuture(null);
        });

        relay(kafka, Instant.now()).publishPendingEvents();
        relay(kafka, Instant.now().plus(Duration.ofHours(1))).publishPendingEvents();

        assertThat(deliveries).hasSize(2);
        EventContract contract = EventContractRegistry.OBLIGATION_FULFILLED_V1;
        for (ProducerRecord<String, String> delivery : deliveries) {
            assertThat(delivery.topic()).isEqualTo(contract.topic());
            assertThat(delivery.key()).isEqualTo(obligationId);
            assertThat(header(delivery, EventHeaders.EVENT_TYPE)).isEqualTo(contract.eventType());
            assertThat(header(delivery, EventHeaders.EVENT_VERSION)).isEqualTo("1");
        }
        assertThat(deliveries.get(1).value()).isEqualTo(deliveries.get(0).value());
        assertThat(header(deliveries.get(1), EventHeaders.EVENT_ID))
                .isEqualTo(header(deliveries.get(0), EventHeaders.EVENT_ID));
        ObligationFulfilledEvent replayed = new ObjectMapper().findAndRegisterModules()
                .readValue(deliveries.get(1).value(), ObligationFulfilledEvent.class);
        assertThat(replayed.obligationId()).isEqualTo(obligationId);
        assertThat(outboxRows(obligationId)).isEqualTo(1);
    }

    private OutboxRelayPublisher relay(KafkaTemplate<String, String> kafka, Instant now) {
        OutboxProperties.Relay settings = new OutboxProperties().getRelay();
        settings.setAckTimeout(Duration.ofMillis(500));
        return new OutboxRelayPublisher(outboxRepository, kafka, new TransactionTemplate(transactions), settings,
                OutboxRelayObserver.NOOP, Clock.fixed(now, ZoneOffset.UTC), "contract-asset-management");
    }

    private static String header(ProducerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private void insert(String status) {
        jdbc.update("""
                INSERT INTO contract_obligations (id, tenant_id, contract_id, obligation_type, title, status,
                    created_by, version)
                VALUES (?, ?, ?, 'SLA', 't', ?, 'it', 0)
                """, UUID.randomUUID(), TENANT_A, contractId, status);
    }

    private String record() throws Exception {
        String body = mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/obligations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"DELIVERABLE\",\"title\":\"Onboarding pack\",\"dueDate\":\"2026-03-31\"}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data.id");
    }

    private int outboxRows(String obligationId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?",
                Integer.class, obligationId);
    }

    private static MockHttpServletRequestBuilder as(UUID tenant, MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("am-1", "Admin").tenant(tenant.toString()).bearer());
    }
}
