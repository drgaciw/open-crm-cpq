package com.opencrm.contract.renewal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import com.opencrm.security.client.OutboundAuth;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.web.client.RestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-462 / BC-07-05 PostgreSQL 16 integration tests covering Flyway V1_29, candidate window filtering,
 * BC-09 {@code RenewalPolicyRecord} hierarchy, idempotent repeat &amp; concurrent creation over the partial unique
 * index, transactional {@code outbox_events} emission, terminal-row reopen, completed {@code APPLIED} prior-term
 * renewal doc eligibility, {@code PRICE_PROTECTION_CONFLICT}, and cross-tenant isolation.
 */
@Tag("integration")
@Testcontainers
@Import({TestJwtDecoderConfiguration.class, RenewalOpportunityIntegrationTest.PricingResolveTestConfig.class})
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class RenewalOpportunityIntegrationTest {

    @TestConfiguration
    static class PricingResolveTestConfig {
        @Bean
        @Primary
        PricingRenewalResolveClient testPricingRenewalResolveClient(OutboundAuth outboundAuth) {
            RestClient restClient = RestClient.builder()
                    .baseUrl("http://pricing.test")
                    .requestInterceptor(outboundAuth.serviceToken())
                    .requestInterceptor(FakePricingResolveHttpServer.interceptor(false))
                    .build();
            return RestPricingRenewalResolveClient.forRestClient(restClient);
        }
    }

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
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper objectMapper;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("DELETE FROM outbox_events");
            jdbc.update("DELETE FROM renewal_opportunities");
            jdbc.update("DELETE FROM renewal_policy_record");
            jdbc.update("DELETE FROM amendment_document_revisions");
            jdbc.update("DELETE FROM amendment_documents");
            jdbc.update("DELETE FROM subscription_rate_periods");
            jdbc.update("DELETE FROM subscriptions");
            jdbc.update("DELETE FROM contract_lines");
            jdbc.update("DELETE FROM contracts");
        });
    }

    @Test
    void candidateQueryFiltersByWindowStatusTermOpenRenewalAndAppliesBc09PolicyPrecedence() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID eligibleContractId = seedContract(TENANT_A, accountId, "C-ELIG-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        UUID openDocContractId = seedContract(TENANT_A, accountId, "C-OPENDOC-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 20));
        UUID withdrawnDocContractId = seedContract(TENANT_A, accountId, "C-WITHDRAWN-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 25));
        seedContract(TENANT_A, accountId, "C-EVERGREEN", "EVERGREEN", "ACTIVE", LocalDate.of(2026, 1, 1), null);
        seedContract(TENANT_A, accountId, "C-EXPIRED", "TERMED", "EXPIRED",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 15));
        seedContract(TENANT_A, accountId, "C-OUTSIDE", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 2, 28));
        seedContract(TENANT_B, UUID.randomUUID(), "C-TENANT-B", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        seedSubscriptionWithExitPeriod(TENANT_A, accountId, eligibleContractId, "CUST-A1",
                new BigDecimal("40000.00"), new BigDecimal("50000.00"));
        seedSubscriptionWithExitPeriod(TENANT_A, accountId, withdrawnDocContractId, "CUST-A1",
                new BigDecimal("20000.00"), new BigDecimal("20000.00"));

        // Account policy 7%, Agreement policy on eligible contract 5% with cap 4% -> AGREEMENT wins, capped at 4% -> 52,000.00
        UUID accountPolicyId = seedPolicy(TENANT_A, "ACCOUNT", accountId, 1, "UPLIFT_PCT", "7.0000", null, null);
        UUID agreementPolicyId = seedPolicy(TENANT_A, "AGREEMENT", eligibleContractId, 1, "UPLIFT_PCT", "5.0000", "4.0000", null);

        // Open DRAFT renewal doc excludes openDocContractId; WITHDRAWN renewal doc does NOT exclude withdrawnDocContractId
        seedRenewalAmendmentDoc(TENANT_A, openDocContractId, "DRAFT");
        seedRenewalAmendmentDoc(TENANT_A, withdrawnDocContractId, "WITHDRAWN");

        mvc.perform(as(TENANT_A, get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].contractId").value(withdrawnDocContractId.toString()))
                .andExpect(jsonPath("$.data[0].upliftPrecedenceLevel").value("ACCOUNT"))
                .andExpect(jsonPath("$.data[0].renewalPolicyId").value(accountPolicyId.toString()))
                .andExpect(jsonPath("$.data[0].priorArr").value(20000.00))
                .andExpect(jsonPath("$.data[0].upliftedArr").value(21400.00))
                .andExpect(jsonPath("$.data[1].contractId").value(eligibleContractId.toString()))
                .andExpect(jsonPath("$.data[1].upliftPrecedenceLevel").value("AGREEMENT"))
                .andExpect(jsonPath("$.data[1].renewalPolicyId").value(agreementPolicyId.toString()))
                .andExpect(jsonPath("$.data[1].priorArr").value(50000.00))
                .andExpect(jsonPath("$.data[1].upliftedArr").value(52000.00))
                .andExpect(jsonPath("$.data[1].capApplied").value(true));
    }

    @Test
    void createIsIdempotentUnderRepeatAndConcurrencyAndAllowsReopenAfterCancel() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID contractId = seedContract(TENANT_A, accountId, "C-IDEM-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        seedSubscriptionWithExitPeriod(TENANT_A, accountId, contractId, "CUST-IDEM",
                new BigDecimal("100000.00"), new BigDecimal("100000.00"));
        seedPolicy(TENANT_A, "ACCOUNT", accountId, 1, "SAME", null, null, null);

        // Concurrent creation race: exactly one 201 (created=true) and one 200 (created=false), one DB row, one event
        CountDownLatch start = new CountDownLatch(1);
        Callable<int[]> invoke = () -> {
            start.await();
            var result = mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"renewalTermMonths\":12}")))
                    .andReturn();
            int httpStatus = result.getResponse().getStatus();
            boolean created = JsonPath.read(result.getResponse().getContentAsString(), "$.data.created");
            return new int[] {httpStatus, created ? 1 : 0};
        };

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<int[]> r1 = pool.submit(invoke);
            Future<int[]> r2 = pool.submit(invoke);
            start.countDown();
            List<Integer> statuses = List.of(r1.get()[0], r2.get()[0]);
            List<Integer> createdFlags = List.of(r1.get()[1], r2.get()[1]);
            assertThat(statuses).containsExactlyInAnyOrder(201, 200);
            assertThat(createdFlags).containsExactlyInAnyOrder(1, 0);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM renewal_opportunities WHERE contract_id = ?",
                Integer.class, contractId)).isEqualTo(1);
        UUID oppId = jdbc.queryForObject("SELECT id FROM renewal_opportunities WHERE contract_id = ?",
                UUID.class, contractId);
        List<Map<String, Object>> outboxRows = jdbc.queryForList(
                "SELECT aggregate_type, aggregate_id, topic, event_type, event_version, published, payload "
                        + "FROM outbox_events ORDER BY id ASC");
        assertThat(outboxRows).hasSize(1);
        Map<String, Object> outboxRow = outboxRows.getFirst();
        assertThat(outboxRow.get("aggregate_type")).isEqualTo(OutboxRenewalOpportunityEventPublisher.AGGREGATE_TYPE);
        assertThat(outboxRow.get("aggregate_id")).isEqualTo(oppId.toString());
        assertThat(outboxRow.get("topic")).isEqualTo(KafkaTopics.RENEWAL_OPPORTUNITY_CREATED);
        assertThat(outboxRow.get("event_type")).isEqualTo(KafkaTopics.RENEWAL_OPPORTUNITY_CREATED);
        assertThat(outboxRow.get("event_version")).isEqualTo(1);
        assertThat(outboxRow.get("published")).isEqualTo(false);
        RenewalOpportunityCreatedEvent payload = objectMapper.readValue(
                (String) outboxRow.get("payload"), RenewalOpportunityCreatedEvent.class);
        assertThat(payload.renewalOpportunityId()).isEqualTo(oppId.toString());
        assertThat(payload.contractId()).isEqualTo(contractId.toString());
        assertThat(payload.renewalStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(payload.renewalEndDate()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(payload.upliftMode()).isEqualTo("SAME");
        assertThat(payload.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(payload.upliftPrecedenceLevel()).isEqualTo("ACCOUNT");

        // Explicit sequential repeat call writes zero additional outbox rows
        mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"renewalTermMonths\":12}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.created").value(false))
                .andExpect(jsonPath("$.data.id").value(oppId.toString()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isEqualTo(1);

        // Now candidate list excludes this contract while OPEN
        mvc.perform(as(TENANT_A, get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        // Cancelling the row frees the partial unique index slot (RN4)
        jdbc.update("UPDATE renewal_opportunities SET status = 'CANCELLED' WHERE contract_id = ?", contractId);

        mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true))
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM renewal_opportunities WHERE contract_id = ?",
                Integer.class, contractId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isEqualTo(2);
    }

    @Test
    void appliedPriorTermRenewalAmendmentDocumentRemainsEligibleAndWritesOutboxRow() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID contractId = seedContract(TENANT_A, accountId, "C-APPLIED-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        seedSubscriptionWithExitPeriod(TENANT_A, accountId, contractId, "CUST-APP-1",
                new BigDecimal("35000.00"), new BigDecimal("42000.00"));
        seedPolicy(TENANT_A, "ACCOUNT", accountId, 1, "SAME", null, null, null);
        seedRenewalAmendmentDoc(TENANT_A, contractId, "APPLIED");

        mvc.perform(as(TENANT_A, get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].contractId").value(contractId.toString()))
                .andExpect(jsonPath("$.data[0].priorArr").value(42000.00));

        var result = mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true))
                .andExpect(jsonPath("$.data.contractId").value(contractId.toString()))
                .andReturn();
        String renewalOppId = JsonPath.read(result.getResponse().getContentAsString(), "$.data.id");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                Integer.class, renewalOppId, KafkaTopics.RENEWAL_OPPORTUNITY_CREATED)).isEqualTo(1);
    }

    @Test
    void enforcesCrossTenantIsolationAndRejectsPriceProtectionConflict() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID contractId = seedContract(TENANT_A, accountId, "C-CONF-1", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        seedSubscriptionWithExitPeriod(TENANT_A, accountId, contractId, "CUST-CONF",
                new BigDecimal("40.00"), new BigDecimal("40.00"));

        // Tenant B sees 404 on Tenant A's contract and zero candidates
        mvc.perform(as(TENANT_B, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")))
                .andExpect(status().isNotFound());
        mvc.perform(as(TENANT_B, get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        // Contradictory scale-4 cap/floor policy (40.0000 with 3.3333% -> 41.3333 cap < 41.3334 floor)
        seedPolicy(TENANT_A, "AGREEMENT", contractId, 1, "UPLIFT_PCT", "3.3333", "3.3333", "3.3333");

        mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("PRICE_PROTECTION_CONFLICT"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM renewal_opportunities WHERE contract_id = ?",
                Integer.class, contractId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test
    void perLineUpliftResolvesSeparatelyPerContractLineAndAggregatesWithoutCrossLineOverride() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID contractId = seedContract(TENANT_A, accountId, "C-PER-LINE", "TERMED", "ACTIVE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        UUID line1Id = UUID.randomUUID();
        UUID line2Id = UUID.randomUUID();
        String accLine1 = "acc-pl-1-" + UUID.randomUUID().toString().substring(0, 6);
        String accLine2 = "acc-pl-2-" + UUID.randomUUID().toString().substring(0, 6);

        jdbc.update("""
                INSERT INTO contract_lines (
                    id, tenant_id, contract_id, line_no, accepted_line_uuid, product_external_id,
                    quantity, status, effective_from, charge_type, license_model, is_permanent, created_by, version)
                VALUES (?, ?, ?, 1, ?, 'SKU-1', 1.0000, 'ACTIVE', DATE '2026-01-01', 'RECURRING', 'SUBSCRIPTION', false, 'it', 0),
                       (?, ?, ?, 2, ?, 'SKU-2', 1.0000, 'ACTIVE', DATE '2026-01-01', 'RECURRING', 'SUBSCRIPTION', false, 'it', 0)
                """, line1Id, TENANT_A, contractId, accLine1, line2Id, TENANT_A, contractId, accLine2);

        String subNum = "SUB-PL-" + UUID.randomUUID().toString().substring(0, 6);
        Long subId = jdbc.queryForObject("""
                INSERT INTO subscriptions (
                    uuid, subscription_number, tenant_id, customer_id, customer_account_id, quote_id,
                    contract_id, status, plan_name, start_date, end_date, mrr, arr, currency_code,
                    erp_sync_status, commercial_revision, is_deleted, version, created_at)
                VALUES (?, ?, ?, 'CUST-PL', ?, 'Q-PL', ?, 'ACTIVE', 'Enterprise', DATE '2026-01-01', DATE '2026-12-31',
                    16.67, 200.00, 'USD', 'PENDING', 0, false, 0, now())
                RETURNING id
                """, Long.class, UUID.randomUUID().toString(), subNum, TENANT_A, accountId, contractId);

        jdbc.update("""
                INSERT INTO subscription_rate_periods (
                    uuid, subscription_id, accepted_line_uuid, accepted_quote_id, product_external_id,
                    sequence, start_month, months, start_date, billing_anchor_date, end_date, effective_end_date,
                    quantity, net_unit_price, net_monthly, annual_run_rate, period_amount, currency_code,
                    provenance, applied, retired, is_deleted, version, created_at)
                VALUES (?, ?, ?, 'Q-PL', 'SKU-1', 1, 1, 12, DATE '2026-01-01', DATE '2026-01-01',
                    DATE '2026-12-31', DATE '2026-12-31', 1, 100.00, 8.33, 100.00, 100.00, 'USD',
                    'ACCEPTED_PRICED', true, false, false, 0, now()),
                       (?, ?, ?, 'Q-PL', 'SKU-2', 1, 1, 12, DATE '2026-01-01', DATE '2026-01-01',
                    DATE '2026-12-31', DATE '2026-12-31', 1, 100.00, 8.33, 100.00, 100.00, 'USD',
                    'ACCEPTED_PRICED', true, false, false, 0, now())
                """, UUID.randomUUID().toString(), subId, accLine1, UUID.randomUUID().toString(), subId, accLine2);

        // Line 1: 100 @ 10% = 110; Line 2: 100 @ 20% = 120 => total 230.00 (not 220.00)
        seedPolicy(TENANT_A, "LINE", line1Id, 1, "UPLIFT_PCT", "10.0000", null, null);
        seedPolicy(TENANT_A, "LINE", line2Id, 1, "UPLIFT_PCT", "20.0000", null, null);

        mvc.perform(as(TENANT_A, get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].priorArr").value(200.00))
                .andExpect(jsonPath("$.data[0].upliftedArr").value(230.00));

        mvc.perform(as(TENANT_A, post("/api/v1/contracts/" + contractId + "/renewal-opportunity")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.priorArr").value(200.00))
                .andExpect(jsonPath("$.data.upliftedArr").value(230.00))
                .andExpect(jsonPath("$.data.upliftPercentPoints").value(15.0));
    }

    private UUID seedContract(
            UUID tenantId, UUID accountId, String number, String termModel, String status,
            LocalDate startDate, LocalDate endDate) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contracts (
                    id, tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 'it', 0)
                """, id, tenantId, number, accountId, termModel, startDate, endDate, status);
        return id;
    }

    private void seedSubscriptionWithExitPeriod(
            UUID tenantId, UUID accountId, UUID contractId, String customerExternalId,
            BigDecimal yr1Arr, BigDecimal exitArr) {
        String subNum = "SUB-" + UUID.randomUUID().toString().substring(0, 8);
        Long subId = jdbc.queryForObject("""
                INSERT INTO subscriptions (
                    uuid, subscription_number, tenant_id, customer_id, customer_account_id, quote_id,
                    contract_id, status, plan_name, start_date, end_date, mrr, arr, currency_code,
                    erp_sync_status, commercial_revision, is_deleted, version, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 'Enterprise', DATE '2025-01-01', DATE '2026-12-31',
                    ?, ?, 'USD', 'PENDING', 0, false, 0, now())
                RETURNING id
                """, Long.class,
                UUID.randomUUID().toString(), subNum, tenantId, customerExternalId, accountId,
                "Q-" + subNum, contractId, yr1Arr.divide(BigDecimal.valueOf(12), 2, java.math.RoundingMode.HALF_UP), yr1Arr);

        String lineUuid = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO subscription_rate_periods (
                    uuid, subscription_id, accepted_line_uuid, accepted_quote_id, product_external_id,
                    sequence, start_month, months, start_date, billing_anchor_date, end_date, effective_end_date,
                    quantity, net_unit_price, net_monthly, annual_run_rate, period_amount, currency_code,
                    provenance, applied, retired, is_deleted, version, created_at)
                VALUES (?, ?, ?, ?, 'SKU-1', 1, 1, 12, DATE '2025-01-01', DATE '2025-01-01',
                    DATE '2025-12-31', DATE '2025-12-31', 1, ?, ?, ?, ?, 'USD',
                    'ACCEPTED_PRICED', true, false, false, 0, now()),
                       (?, ?, ?, ?, 'SKU-1', 2, 13, 12, DATE '2026-01-01', DATE '2025-01-01',
                    DATE '2026-12-31', DATE '2026-12-31', 1, ?, ?, ?, ?, 'USD',
                    'ACCEPTED_PRICED', true, false, false, 0, now())
                """,
                UUID.randomUUID().toString(), subId, lineUuid, "Q-" + subNum,
                yr1Arr, yr1Arr.divide(BigDecimal.valueOf(12), 2, java.math.RoundingMode.HALF_UP), yr1Arr, yr1Arr,
                UUID.randomUUID().toString(), subId, lineUuid, "Q-" + subNum,
                exitArr, exitArr.divide(BigDecimal.valueOf(12), 2, java.math.RoundingMode.HALF_UP), exitArr, exitArr);
    }

    private UUID seedPolicy(
            UUID tenantId, String scopeKind, UUID scopeRef, int version, String mode,
            String pct, String maxInc, String minInc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renewal_policy_record (
                    id, tenant_id, scope_kind, scope_ref, policy_version, mode,
                    uplift_percent_points, max_increase_pct, min_increase_pct, status, created_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 'it', 0)
                """, id, tenantId, scopeKind, scopeRef, version, mode,
                pct == null ? null : new BigDecimal(pct),
                maxInc == null ? null : new BigDecimal(maxInc),
                minInc == null ? null : new BigDecimal(minInc));
        return id;
    }

    private void seedRenewalAmendmentDoc(UUID tenantId, UUID contractId, String status) {
        UUID id = UUID.randomUUID();
        String digest = "0".repeat(64);
        String revStatus = switch (status) {
            case "WITHDRAWN" -> "WITHDRAWN";
            case "APPLIED" -> "EXECUTED";
            default -> "OPEN";
        };
        LocalDate docEffectiveDate = "APPLIED".equals(status)
                ? LocalDate.of(2026, 1, 1)
                : LocalDate.of(2027, 1, 1);
        LocalDate actionDate = "APPLIED".equals(status) ? docEffectiveDate : LocalDate.of(2026, 11, 1);
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("""
                    INSERT INTO amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision,
                        intent, initiation_trigger, request_identifier, provisional_number, document_kind, status,
                        current_revision_no, signature_policy, action_date, contract_effective_date,
                        currency_code, tcv_delta, arr_delta, one_time_total, credit_total, content_digest,
                        evidence_class, legal_hold, is_deleted, created_by, version)
                    VALUES (?, ?, ?, ?, 1, 'RENEW', 'MANUAL', ?, ?, 'RENEWAL', ?,
                        1, 'CLICK_THROUGH', ?, ?,
                        'USD', 0, 0, 0, 0, ?,
                        'STANDARD', false, false, 'it', 0)
                    """, id, tenantId, contractId, UUID.randomUUID(), "REQ-" + id, "PROV-" + id,
                    status, actionDate, docEffectiveDate, digest);
            jdbc.update("""
                    INSERT INTO amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision, target_quote_id,
                        content_digest, inputs_snapshot_ref, status_at_close, created_by, version)
                    VALUES (?, 1, ?, 1, ?, ?, 'snap://it', ?, 'it', 0)
                    """, id, tenantId, UUID.randomUUID(), digest, revStatus);
        });
    }

    private static MockHttpServletRequestBuilder as(UUID tenant, MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("am-1", "Admin").tenant(tenant.toString()).bearer());
    }
}
