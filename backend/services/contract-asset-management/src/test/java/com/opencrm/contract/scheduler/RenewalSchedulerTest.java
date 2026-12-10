package com.opencrm.contract.scheduler;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SubscriptionRenewalEligibleEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.renewalsettings.ContractRenewalSettings;
import com.opencrm.contract.renewalsettings.ContractRenewalSettingsRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RenewalSchedulerTest {

    private static final LocalDate TERM_END = LocalDate.of(2027, 5, 31);
    private static final LocalDate WINDOW = LocalDate.of(2027, 5, 1);
    private static final String KEY = "15:2027-05-31:2027-05-01";
    /** DRG-596: 60 days before {@link #TERM_END}, inside the default 90-day kickoff lead window. */
    private static final LocalDate AS_OF = TERM_END.minusDays(60);
    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000596");
    private static final UUID CONTRACT = UUID.fromString("00000000-0000-0000-0000-00000000c596");

    private SubscriptionRepository subscriptions;
    private ContractRenewalSettingsRepository renewalSettings;
    private OutboxEventPublisher publisher;
    private JdbcTemplate jdbc;
    private PlatformTransactionManager transactions;
    private RenewalScheduler scheduler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        subscriptions = mock(SubscriptionRepository.class);
        renewalSettings = mock(ContractRenewalSettingsRepository.class);
        publisher = mock(OutboxEventPublisher.class);
        jdbc = mock(JdbcTemplate.class);
        transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1);
        when(subscriptions.findKickoffCandidates(any(), any())).thenReturn(List.of(subscription(15L, TERM_END, WINDOW)));
        // Existing DRG-545 dedupe cases run with the contract opted in (DRG-596 kickoff gating).
        when(renewalSettings.findByTenantIdAndContractId(TENANT, CONTRACT))
                .thenReturn(Optional.of(settings(true, 90)));
        scheduler = schedulerAt(AS_OF);
    }

    private RenewalScheduler schedulerAt(LocalDate asOf) {
        Clock clock = Clock.fixed(asOf.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC);
        return new RenewalScheduler(subscriptions, renewalSettings, publisher, jdbc, transactions, clock);
    }

    @Test
    @DisplayName("two nightly runs write one outbox row keyed by subscription, term end and window")
    void secondNightSkipsTheSameTerm() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1, 0);

        scheduler.checkRenewalEligibility();
        scheduler.checkRenewalEligibility();

        verify(publisher, times(1)).publish(
                eq(RenewalScheduler.AGGREGATE_TYPE),
                eq(KEY),
                eq(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1),
                eq(event(15L, TERM_END, WINDOW)));
    }

    @Test
    @DisplayName("a durable claim already stored for the key is not published again")
    void existingDurableClaimIsNotRepublished() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(0);

        scheduler.checkRenewalEligibility();

        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a new term end is a new key and is published")
    void newTermPublishesAgain() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1);
        LocalDate nextTerm = LocalDate.of(2027, 6, 15);
        when(subscriptions.findKickoffCandidates(any(), any()))
                .thenReturn(List.of(subscription(15L, TERM_END, WINDOW)))
                .thenReturn(List.of(subscription(15L, nextTerm, WINDOW)));

        scheduler.checkRenewalEligibility();
        scheduler.checkRenewalEligibility();

        verify(publisher).publish(
                eq(RenewalScheduler.AGGREGATE_TYPE),
                eq("15:2027-06-15:2027-05-01"),
                eq(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1),
                eq(event(15L, nextTerm, WINDOW)));
    }

    @Test
    @DisplayName("a moved renewal window is a new key and is published")
    void movedWindowPublishesAgain() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1);
        LocalDate moved = LocalDate.of(2027, 4, 1);
        when(subscriptions.findKickoffCandidates(any(), any())).thenReturn(List.of(subscription(15L, TERM_END, moved)));

        scheduler.checkRenewalEligibility();

        verify(publisher).publish(
                eq(RenewalScheduler.AGGREGATE_TYPE),
                eq("15:2027-05-31:2027-04-01"),
                eq(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1),
                eq(event(15L, TERM_END, moved)));
    }

    @Test
    @DisplayName("one subscription's publish failure does not skip the next")
    void publishFailureDoesNotStopTheBatch() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1);
        when(subscriptions.findKickoffCandidates(any(), any())).thenReturn(List.of(
                subscription(15L, TERM_END, WINDOW),
                subscription(16L, TERM_END, WINDOW)));
        doThrow(new IllegalStateException("outbox down"))
                .when(publisher).publish(any(), eq(KEY), any(), any());

        scheduler.checkRenewalEligibility();

        verify(transactions).rollback(any());
        verify(transactions).commit(any());
        verify(publisher).publish(
                eq(RenewalScheduler.AGGREGATE_TYPE),
                eq("16:2027-05-31:2027-05-01"),
                eq(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1),
                eq(event(16L, TERM_END, WINDOW)));
    }

    @Test
    @DisplayName("DRG-596: the scan asks for active contract-linked terms ending within the 365-day lead horizon")
    void scanQueriesTheKickoffHorizon() {
        scheduler.checkRenewalEligibility();

        verify(subscriptions).findKickoffCandidates(AS_OF, AS_OF.plusDays(365));
    }

    @Test
    @DisplayName("DRG-596: no settings row means safe defaults (kickoff off): no claim, no publish")
    void missingSettingsRowDoesNotClaimOrPublish() {
        when(renewalSettings.findByTenantIdAndContractId(TENANT, CONTRACT)).thenReturn(Optional.empty());

        scheduler.checkRenewalEligibility();

        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-596: kickoff disabled on the contract: no claim, no publish")
    void kickoffDisabledDoesNotClaimOrPublish() {
        when(renewalSettings.findByTenantIdAndContractId(TENANT, CONTRACT))
                .thenReturn(Optional.of(settings(false, 90)));

        scheduler.checkRenewalEligibility();

        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-596: kickoff enabled, lead 90, one day before the window opens (end - 91): nothing")
    void dayBeforeLeadWindowDoesNotPublish() {
        schedulerAt(TERM_END.minusDays(91)).checkRenewalEligibility();

        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-596: kickoff enabled, lead 90, first day of the window (end - 90): published once")
    void firstDayOfLeadWindowPublishesOnce() {
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1, 0);
        RenewalScheduler windowOpen = schedulerAt(TERM_END.minusDays(90));

        windowOpen.checkRenewalEligibility();
        windowOpen.checkRenewalEligibility();

        verify(publisher, times(1)).publish(
                eq(RenewalScheduler.AGGREGATE_TYPE),
                eq(KEY),
                eq(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1),
                eq(event(15L, TERM_END, WINDOW)));
    }

    @Test
    @DisplayName("DRG-596: the term end date itself is outside the window: nothing")
    void termEndDayDoesNotPublish() {
        schedulerAt(TERM_END).checkRenewalEligibility();

        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-596: a subscription with no contract has no settings to opt in: nothing")
    void subscriptionWithoutContractDoesNotPublish() {
        when(subscriptions.findKickoffCandidates(any(), any()))
                .thenReturn(List.of(subscription(15L, TERM_END, WINDOW, TENANT, null)));

        scheduler.checkRenewalEligibility();

        verify(renewalSettings, never()).findByTenantIdAndContractId(any(), any());
        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-596: a subscription with no tenant cannot be matched to settings: nothing")
    void subscriptionWithoutTenantDoesNotPublish() {
        when(subscriptions.findKickoffCandidates(any(), any()))
                .thenReturn(List.of(subscription(15L, TERM_END, WINDOW, null, CONTRACT)));

        scheduler.checkRenewalEligibility();

        verify(jdbc, never()).update(anyString(), any(), any(), any(), any());
        verify(publisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    void dedupeKeyUsesSubscriptionIdTermEndAndWindow() {
        assertThat(SubscriptionRenewalEligibleEvent.dedupeKey("15", TERM_END, WINDOW)).isEqualTo(KEY);
        assertThat(SubscriptionRenewalEligibleEvent.dedupeKey("15", TERM_END, null)).isEqualTo("15:2027-05-31:none");
    }

    @Test
    void dedupeKeyRejectsBlankIdNullTermEndColonAndOverlongId() {
        assertThatThrownBy(() -> SubscriptionRenewalEligibleEvent.dedupeKey(" ", TERM_END, WINDOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SubscriptionRenewalEligibleEvent.dedupeKey("15", null, WINDOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SubscriptionRenewalEligibleEvent.dedupeKey("15:x", TERM_END, WINDOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SubscriptionRenewalEligibleEvent.dedupeKey("s".repeat(90), TERM_END, WINDOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Subscription subscription(long id, LocalDate termEnd, LocalDate window) {
        return subscription(id, termEnd, window, TENANT, CONTRACT);
    }

    private static Subscription subscription(long id, LocalDate termEnd, LocalDate window,
                                             UUID tenantId, UUID contractId) {
        return Subscription.builder()
                .id(id)
                .tenantId(tenantId)
                .contractId(contractId)
                .subscriptionNumber("SUB-" + id)
                .customerId("C-1")
                .quoteId("Q-1")
                .status(SubscriptionStatus.ACTIVE)
                .planName("Enterprise")
                .usageBand("high")
                .startDate(termEnd.minusYears(1))
                .endDate(termEnd)
                .renewalDate(window)
                .build();
    }

    private static ContractRenewalSettings settings(boolean kickoffEnabled, int leadDays) {
        return ContractRenewalSettings.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .contractId(CONTRACT)
                .autoKickoffEnabled(kickoffEnabled)
                .autoKickoffLeadDays(leadDays)
                .createdBy("test")
                .build();
    }

    private static SubscriptionRenewalEligibleEvent event(long id, LocalDate termEnd, LocalDate window) {
        String key = SubscriptionRenewalEligibleEvent.dedupeKey(Long.toString(id), termEnd, window);
        return new SubscriptionRenewalEligibleEvent(Long.toString(id), window, "Enterprise", "high", key);
    }

    /**
     * Two scheduler runs against PostgreSQL. The relay stays off (ADR-018 default); the assertion is the outbox row.
     */
    @Nested
    @Tag("integration")
    @Testcontainers(disabledWithoutDocker = true)
    @SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
            "spring.profiles.active=test",
            "spring.kafka.listener.auto-startup=false",
            "opencrm.erp-sync.enabled=false",
            "opencrm.subscription-ramp.enabled=false",
            "opencrm.outbox.relay.enabled=false"
    })
    class NightlyReplay {

        @Container
        static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

        @DynamicPropertySource
        static void database(DynamicPropertyRegistry registry) {
            registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                    + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
            registry.add("spring.datasource.username", POSTGRES::getUsername);
            registry.add("spring.datasource.password", POSTGRES::getPassword);
        }

        private static final UUID IT_TENANT = UUID.fromString("00000000-0000-0000-0000-0000000a0596");

        @Autowired RenewalScheduler scheduler;
        @Autowired SubscriptionRepository repository;
        @Autowired ContractHeaderRepository contracts;
        @Autowired ContractRenewalSettingsRepository renewalSettings;
        @Autowired PlatformTransactionManager transactionManager;
        @Autowired JdbcTemplate jdbc;
        @Autowired ObjectMapper objectMapper;

        @Test
        @DisplayName("two nightly runs emit one outbox row; a new term emits a second")
        void twoNightsEmitOnceUntilTheTermChanges() throws Exception {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            // DRG-596: inside the default 90-day kickoff lead window of an opted-in contract.
            LocalDate termEnd = today.plusDays(60);
            LocalDate window = today.minusDays(1);
            Subscription saved = optedIn(repository.saveAndFlush(
                    eligible("SUB-" + UUID.randomUUID(), termEnd, window)), true, 90);
            String key = SubscriptionRenewalEligibleEvent.dedupeKey(
                    saved.getId().toString(), termEnd, window);

            scheduler.checkRenewalEligibility();
            scheduler.checkRenewalEligibility();

            assertThat(outboxCount(key)).isEqualTo(1L);
            JsonNode payload = objectMapper.readTree(payload(key));
            assertThat(payload.get("dedupeKey").asText()).isEqualTo(key);
            assertThat(payload.get("subscriptionId").asText()).isEqualTo(saved.getId().toString());
            assertThat(jdbc.queryForObject(
                    "SELECT event_type FROM outbox_events WHERE aggregate_id = ?",
                    String.class, key))
                    .isEqualTo(EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1.topic());

            jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", key);
            scheduler.checkRenewalEligibility();
            assertThat(outboxCount(key)).isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM renewal_eligibility_publications WHERE dedupe_key = ?", Long.class, key))
                    .isEqualTo(1L);

            // Still within the 90-day lead window and the 365-day scan horizon.
            LocalDate nextTerm = termEnd.plusDays(20);
            saved.setEndDate(nextTerm);
            repository.saveAndFlush(saved);
            String nextKey = SubscriptionRenewalEligibleEvent.dedupeKey(
                    saved.getId().toString(), nextTerm, window);

            scheduler.checkRenewalEligibility();

            assertThat(outboxCount(key)).isZero();
            assertThat(outboxCount(nextKey)).isEqualTo(1L);
        }

        @Test
        void upgradeSeedsReceiptsForPreviouslyEmittedCompositeKeys() {
            String schema = "renewal_receipt_upgrade";
            var migration = org.flywaydb.core.Flyway.configure()
                    .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                    .schemas(schema).defaultSchema(schema).locations("classpath:db/migration");
            migration.target("1.7").load().migrate();
            String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                    + "currentSchema=" + schema;
            JdbcTemplate upgrade = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                    url, POSTGRES.getUsername(), POSTGRES.getPassword()));
            Long id = upgrade.queryForObject("""
                    INSERT INTO subscriptions(uuid, subscription_number, customer_id, quote_id, plan_name, start_date, end_date)
                    VALUES(gen_random_uuid(), 'UPGRADE', 'customer', 'quote', 'plan', DATE '2026-01-01', DATE '2026-12-31')
                    RETURNING id
                    """, Long.class);
            String key = id + ":2026-12-31:none";
            upgrade.update("""
                    INSERT INTO outbox_events(uuid, aggregate_type, aggregate_id, event_type, payload)
                    VALUES(gen_random_uuid(), 'Subscription', ?, 'cpq.subscription.renewal.eligible', '{}')
                    """, key);
            migration.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();
            assertThat(upgrade.queryForObject(
                    "SELECT count(*) FROM renewal_eligibility_publications WHERE dedupe_key = ?", Long.class, key))
                    .isEqualTo(1L);
            upgrade.update("DELETE FROM outbox_events WHERE aggregate_id = ?", key);
            assertThat(upgrade.queryForObject(
                    "SELECT count(*) FROM renewal_eligibility_publications WHERE dedupe_key = ?", Long.class, key))
                    .isEqualTo(1L);
        }

        @Test
        void overlappingScansLeaveOneDurableReceiptAndOneOutboxRow() throws Exception {
            LocalDate end = LocalDate.now(ZoneOffset.UTC).plusDays(70);
            LocalDate window = LocalDate.now(ZoneOffset.UTC).minusDays(1);
            Subscription saved = optedIn(repository.saveAndFlush(
                    eligible("SUB-RACE-" + UUID.randomUUID(), end, window)), true, 90);
            String key = SubscriptionRenewalEligibleEvent.dedupeKey(saved.getId().toString(), end, window);
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> { start.await(); scheduler.checkRenewalEligibility(); return null; });
                var second = pool.submit(() -> { start.await(); scheduler.checkRenewalEligibility(); return null; });
                start.countDown();
                first.get(30, java.util.concurrent.TimeUnit.SECONDS);
                second.get(30, java.util.concurrent.TimeUnit.SECONDS);
            }
            assertThat(outboxCount(key)).isEqualTo(1L);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM renewal_eligibility_publications WHERE dedupe_key = ?", Long.class, key))
                    .isEqualTo(1L);
        }

        @Test
        @DisplayName("DRG-596: opted-out contracts emit nothing and claim nothing; a later opt-in publishes")
        void optedOutContractsEmitNothingUntilOptIn() {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            LocalDate termEnd = today.plusDays(30);
            LocalDate window = today.minusDays(1);
            Subscription noRow = linked(repository.saveAndFlush(
                    eligible("SUB-NOROW-" + UUID.randomUUID(), termEnd, window)), seedContract());
            Subscription disabled = optedIn(repository.saveAndFlush(
                    eligible("SUB-OFF-" + UUID.randomUUID(), termEnd, window)), false, 90);
            Subscription tooEarly = optedIn(repository.saveAndFlush(
                    eligible("SUB-EARLY-" + UUID.randomUUID(), today.plusDays(91), window)), true, 90);
            Subscription unlinked = repository.saveAndFlush(
                    eligible("SUB-NOCONTRACT-" + UUID.randomUUID(), termEnd, window));
            String noRowKey = SubscriptionRenewalEligibleEvent.dedupeKey(noRow.getId().toString(), termEnd, window);
            String disabledKey = SubscriptionRenewalEligibleEvent.dedupeKey(
                    disabled.getId().toString(), termEnd, window);
            String tooEarlyKey = SubscriptionRenewalEligibleEvent.dedupeKey(
                    tooEarly.getId().toString(), today.plusDays(91), window);
            String unlinkedKey = SubscriptionRenewalEligibleEvent.dedupeKey(
                    unlinked.getId().toString(), termEnd, window);

            scheduler.checkRenewalEligibility();

            for (String key : List.of(noRowKey, disabledKey, tooEarlyKey, unlinkedKey)) {
                assertThat(outboxCount(key)).as("outbox rows for %s", key).isZero();
                assertThat(claimCount(key)).as("claims for %s", key).isZero();
            }

            // No claim was taken while opted out, so opting in later still publishes the term once.
            saveSettings(noRow.getContractId(), true, 90);
            scheduler.checkRenewalEligibility();
            scheduler.checkRenewalEligibility();

            assertThat(outboxCount(noRowKey)).isEqualTo(1L);
            assertThat(claimCount(noRowKey)).isEqualTo(1L);
            assertThat(outboxCount(disabledKey)).isZero();
            assertThat(outboxCount(unlinkedKey)).isZero();
        }

        /** Links the subscription to a fresh contract with the given kickoff settings. */
        private Subscription optedIn(Subscription subscription, boolean kickoffEnabled, int leadDays) {
            ContractHeader contract = seedContract();
            saveSettings(contract.getId(), kickoffEnabled, leadDays);
            return linked(subscription, contract);
        }

        /** {@code Subscription.contractId} is read-only on the entity, so the link is written with SQL. */
        private Subscription linked(Subscription subscription, ContractHeader contract) {
            jdbc.update("UPDATE subscriptions SET tenant_id = ?, contract_id = ? WHERE id = ?",
                    IT_TENANT, contract.getId(), subscription.getId());
            return repository.findById(subscription.getId()).orElseThrow();
        }

        private ContractHeader seedContract() {
            return new TransactionTemplate(transactionManager).execute(tx -> contracts.saveAndFlush(
                    ContractHeader.builder()
                            .tenantId(IT_TENANT)
                            .contractNumber("C-596-" + UUID.randomUUID().toString().substring(0, 8))
                            .customerAccountId(UUID.randomUUID())
                            .termModel(TermModel.TERMED)
                            .startDate(LocalDate.of(2026, 1, 1))
                            .endDate(LocalDate.of(2026, 12, 31))
                            .status(ContractStatus.ACTIVE)
                            .lastExecutedSeq(0)
                            .precedenceFlag(false)
                            .createdBy("it-seed")
                            .build()));
        }

        private void saveSettings(UUID contractId, boolean kickoffEnabled, int leadDays) {
            renewalSettings.saveAndFlush(ContractRenewalSettings.builder()
                    .id(UUID.randomUUID())
                    .tenantId(IT_TENANT)
                    .contractId(contractId)
                    .autoKickoffEnabled(kickoffEnabled)
                    .autoKickoffLeadDays(leadDays)
                    .createdBy("it-seed")
                    .build());
        }

        private long claimCount(String key) {
            Long count = jdbc.queryForObject(
                    "SELECT count(*) FROM renewal_eligibility_publications WHERE dedupe_key = ?", Long.class, key);
            return count == null ? 0L : count;
        }

        private static Subscription eligible(String number, LocalDate termEnd, LocalDate window) {
            return Subscription.builder()
                    .subscriptionNumber(number)
                    .customerId("C-IT")
                    .quoteId("Q-IT")
                    .status(SubscriptionStatus.ACTIVE)
                    .planName("Enterprise")
                    .usageBand("mid")
                    .startDate(termEnd.minusYears(1))
                    .endDate(termEnd)
                    .renewalDate(window)
                    .arr(new BigDecimal("12000.00"))
                    .currencyCode("USD")
                    .build();
        }

        private long outboxCount(String key) {
            Long count = jdbc.queryForObject(
                    "SELECT count(*) FROM outbox_events WHERE aggregate_type = ? AND aggregate_id = ?",
                    Long.class, RenewalScheduler.AGGREGATE_TYPE, key);
            return count == null ? 0L : count;
        }

        private String payload(String key) {
            return jdbc.queryForObject(
                    "SELECT payload FROM outbox_events WHERE aggregate_id = ?",
                    String.class, key);
        }
    }
}
