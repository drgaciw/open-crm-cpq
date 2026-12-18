package com.opencrm.contract.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.RampAppliedEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.service.SubscriptionActivationService;
import com.opencrm.contract.service.SubscriptionService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-469 (OQ6 A): the PENDING to ACTIVE status change and its {@code SubscriptionActivated} outbox row commit
 * together and roll back together, on real PostgreSQL with the CAM Flyway schema.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class SubscriptionActivatedOutboxIntegrationTest {

    static final String TOPIC = "cpq.subscription.activated";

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
    @Autowired OutboxEventPublisher outbox;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ErpAdapter erp;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void apiActivationCommitsActiveStatusAndOneOutboxRowTogether() throws Exception {
        when(erp.syncToErp(any())).thenReturn("ERP-469");
        UUID tenant = UUID.randomUUID();
        Subscription pending = pending(tenant);
        String line = withLine(pending);

        subscriptions.activate(pending.getId());

        assertThat(repository.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(activatedRows(pending)).isEqualTo(1L);
        var row = jdbc.queryForMap("SELECT uuid, aggregate_type, payload FROM outbox_events "
                + "WHERE aggregate_id=? AND topic=?", pending.getSubscriptionNumber(), TOPIC);
        JsonNode payload = mapper.readTree(String.valueOf(row.get("payload")));
        assertThat(row.get("aggregate_type")).isEqualTo("Subscription");
        assertThat(row.get("uuid")).as("envelope eventId equals payload eventId")
                .isEqualTo(payload.get("eventId").asText())
                .isEqualTo(SubscriptionActivationService.eventIdFor(pending.getSubscriptionNumber()).toString());
        assertThat(payload.get("eventType").asText()).isEqualTo("SubscriptionActivated");
        assertThat(payload.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(payload.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(payload.get("activationSource").asText()).isEqualTo("API");
        assertThat(payload.get("tenantId").asText()).isEqualTo(tenant.toString());
        assertThat(payload.get("subscriptionUuid").asText()).isEqualTo(pending.getUuid());
        assertThat(payload.get("lines").get(0).get("acceptedLineUuid").asText()).isEqualTo(line);
        assertThat(payload.get("lines").get(0).has("contractLineId"))
                .as("no contract_lines row exists, so no id is synthesized").isFalse();
    }

    @Test
    void statusChangeAndOutboxRowRollBackTogether() {
        when(erp.syncToErp(any())).thenReturn("ERP-469");
        Subscription pending = pending(UUID.randomUUID());
        withLine(pending);

        tx().executeWithoutResult(status -> {
            subscriptions.activate(pending.getId());
            assertThat(activatedRows(pending)).isEqualTo(1L);
            status.setRollbackOnly();
        });

        assertThat(repository.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(SubscriptionStatus.PENDING);
        assertThat(activatedRows(pending)).isZero();
    }

    @Test
    void outboxFailureRollsBackTheActivation() {
        when(erp.syncToErp(any())).thenReturn("ERP-469");
        Subscription pending = pending(UUID.randomUUID());
        withLine(pending);
        // Occupy the activation's stable envelope id, so the SubscriptionActivated outbox insert itself fails.
        tx().executeWithoutResult(_ -> outbox.publish("Decoy", "decoy-" + pending.getSubscriptionNumber(),
                EventContractRegistry.RAMP_APPLIED_V1, RampAppliedEvent.builder().subscriptionNumber("decoy").build(),
                SubscriptionActivationService.eventIdFor(pending.getSubscriptionNumber())));

        assertThatThrownBy(() -> subscriptions.activate(pending.getId())).isInstanceOf(RuntimeException.class);

        assertThat(repository.findById(pending.getId()).orElseThrow().getStatus())
                .as("no compensation: the activation itself rolled back").isEqualTo(SubscriptionStatus.PENDING);
        assertThat(activatedRows(pending)).isZero();
        verify(erp, never()).syncToErp(any());
    }

    private Subscription pending(UUID tenant) {
        String identity = UUID.randomUUID().toString();
        return tx().execute(_ -> repository.saveAndFlush(Subscription.builder()
                .subscriptionNumber("SUB-" + identity).tenantId(tenant).customerId("C-469").quoteId(identity)
                .planName("DRG-469 fixture").startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2027, 12, 31))
                .status(SubscriptionStatus.PENDING).mrr(new BigDecimal("100")).arr(new BigDecimal("1200"))
                .erpSyncStatus("PENDING").build()));
    }

    /** A future-dated period, so activation applies no ramp step and only the activation row is written. */
    private String withLine(Subscription subscription) {
        String line = UUID.randomUUID().toString();
        LocalDate start = subscription.getStartDate();
        tx().executeWithoutResult(_ -> rates.saveAndFlush(SubscriptionRatePeriod.builder()
                .subscriptionId(subscription.getId()).acceptedLineUuid(line).sequence(1).startDate(start)
                .billingAnchorDate(start).startMonth(1).months(12).quantity(new BigDecimal("10"))
                .netUnitPrice(new BigDecimal("10")).endDate(subscription.getEndDate())
                .effectiveEndDate(subscription.getEndDate()).netMonthly(new BigDecimal("100"))
                .annualRunRate(new BigDecimal("1200")).periodAmount(new BigDecimal("1200")).currencyCode("USD")
                .productType("SAAS_SEAT_NAMED").lineItemType("SAAS_SEAT_NAMED").billingFrequency("MONTHLY")
                .provenance("ACCEPTED_PRICED").build()));
        return line;
    }

    private long activatedRows(Subscription subscription) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?", Long.class,
                subscription.getSubscriptionNumber(), TOPIC);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }
}
