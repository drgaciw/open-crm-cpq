package com.opencrm.contract.service;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.controller.SubscriptionController;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.dto.SubscriptionLineDto;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-469 AC-2 on real PostgreSQL: GET /api/v1/subscriptions/{id} reads stored rate periods,
 * enriches lines with the canonical contract_lines id (DRG-665, V1_16) when a row exists,
 * and returns the same ramp schedule the ramp-schedule read builds.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class SubscriptionDetailIntegrationTest {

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

    @Autowired SubscriptionController controller;
    @Autowired SubscriptionService subscriptionService;
    @Autowired SubscriptionRepository subscriptions;
    @Autowired SubscriptionRatePeriodRepository rates;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ErpAdapter erp;

    @Test
    void getByIdReadsLinesContractLineIdTermAndRampSchedule() {
        UUID tenant = UUID.randomUUID();
        UUID contractId = UUID.randomUUID();
        UUID contractLineId = UUID.randomUUID();
        String rampLine = UUID.randomUUID().toString();
        String flatLine = UUID.randomUUID().toString();
        insertContract(contractId, tenant);
        jdbc.update("""
                INSERT INTO contract_lines (
                    id, tenant_id, contract_id, line_no, accepted_line_uuid, product_external_id,
                    quantity, status, effective_from, charge_type, created_by, version)
                VALUES (?, ?, ?, 1, ?, 'SKU-RAMP', 10, 'ACTIVE', DATE '2027-01-01', 'RECURRING', 'it', 0)
                """, contractLineId, tenant, contractId, rampLine);
        Subscription subscription = subscription(tenant);
        rates.saveAndFlush(period(subscription, rampLine, "SKU-RAMP", 1, "2027-01-01", "2027-12-31", "10", "250"));
        rates.saveAndFlush(period(subscription, rampLine, "SKU-RAMP", 2, "2028-01-01", "2028-12-31", "20", "500"));
        rates.saveAndFlush(period(subscription, flatLine, "SKU-FLAT", 1, "2027-01-01", "2028-12-31", "3", "75"));

        SubscriptionDto dto = controller.getById(subscription.getId()).getData();

        assertThat(dto.getId()).isEqualTo(subscription.getId());
        assertThat(dto.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(dto.getEndDate()).isEqualTo(LocalDate.of(2028, 12, 31));
        assertThat(dto.getTermMonths()).isEqualTo(24);
        assertThat(dto.getLines()).extracting(subscriptionLine -> subscriptionLine.acceptedLineUuid())
                .containsExactlyInAnyOrder(rampLine, flatLine);
        SubscriptionLineDto ramp = line(dto, rampLine);
        assertThat(ramp.contractLineId()).isEqualTo(contractLineId);
        assertThat(ramp.productExternalId()).isEqualTo("SKU-RAMP");
        assertThat(ramp.billingFrequency()).isEqualTo("MONTHLY");
        assertThat(ramp.quantity()).isEqualByComparingTo("10");
        SubscriptionLineDto flat = line(dto, flatLine);
        assertThat(flat.contractLineId()).isNull();
        assertThat(flat.quantity()).isEqualByComparingTo("3");
        assertThat(dto.getRampSchedule()).isNotNull();
        assertThat(dto.getRampSchedule().subscriptionNumber()).isEqualTo(subscription.getSubscriptionNumber());
        assertThat(dto.getRampSchedule().lines()).hasSize(2);
        assertThat(dto.getRampSchedule().lines().stream()
                .filter(line -> line.acceptedLineUuid().equals(rampLine)).findFirst().orElseThrow().periods())
                .hasSize(2);
        // read-only: GET does not touch contract_line_id on the subscription
        assertThat(subscriptions.findById(subscription.getId()).orElseThrow().getContractLineId()).isNull();
    }

    @Test
    void flatSubscriptionHasLinesButNoRampAndListsStayLean() {
        Subscription subscription = subscription(null);
        String line = UUID.randomUUID().toString();
        rates.saveAndFlush(period(subscription, line, "SKU-FLAT", 1, "2027-01-01", "2028-12-31", "5", "125"));

        SubscriptionDto dto = controller.getById(subscription.getId()).getData();

        assertThat(dto.getLines()).singleElement().satisfies(value -> {
            assertThat(value.acceptedLineUuid()).isEqualTo(line);
            assertThat(value.contractLineId()).isNull();
        });
        assertThat(dto.getRampSchedule()).isNull();
        assertThat(subscriptionService.getByCustomerId(subscription.getCustomerId()))
                .singleElement().satisfies(listed -> {
                    assertThat(listed.getLines()).isNull();
                    assertThat(listed.getRampSchedule()).isNull();
                    assertThat(listed.getTermMonths()).isNull();
                });
    }

    private static SubscriptionLineDto line(SubscriptionDto dto, String acceptedLineUuid) {
        return dto.getLines().stream().filter(value -> value.acceptedLineUuid().equals(acceptedLineUuid))
                .findFirst().orElseThrow();
    }

    private Subscription subscription(UUID tenant) {
        String identity = UUID.randomUUID().toString();
        return subscriptions.saveAndFlush(Subscription.builder().subscriptionNumber("SUB-" + identity)
                .customerId("C-" + identity).quoteId(identity).tenantId(tenant).planName("DRG-469 fixture")
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2028, 12, 31))
                .status(SubscriptionStatus.PENDING).mrr(new BigDecimal("325")).arr(new BigDecimal("3900"))
                .erpSyncStatus("PENDING").build());
    }

    private static SubscriptionRatePeriod period(Subscription subscription, String line, String sku, int sequence,
                                                 String start, String end, String quantity, String monthly) {
        LocalDate from = LocalDate.parse(start);
        LocalDate to = LocalDate.parse(end);
        return SubscriptionRatePeriod.builder().subscriptionId(subscription.getId()).acceptedLineUuid(line)
                .sequence(sequence).startMonth((sequence - 1) * 12 + 1).months(12).startDate(from)
                .billingAnchorDate(LocalDate.of(2027, 1, 1)).endDate(to).effectiveEndDate(to)
                .quantity(new BigDecimal(quantity)).netUnitPrice(new BigDecimal("25"))
                .netMonthly(new BigDecimal(monthly)).annualRunRate(new BigDecimal(monthly).multiply(BigDecimal.valueOf(12)))
                .periodAmount(new BigDecimal(monthly).multiply(BigDecimal.valueOf(12))).currencyCode("USD")
                .productExternalId(sku).productName("Plan " + sku).productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED").billingFrequency("MONTHLY").provenance("ACCEPTED_PRICED").build();
    }

    private void insertContract(UUID contractId, UUID tenantId) {
        jdbc.update("""
                INSERT INTO contracts (
                    id, tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by, version)
                VALUES (?, ?, ?, ?, 'TERMED', DATE '2027-01-01', DATE '2028-12-31',
                        'ACTIVE', 0, 'it', 0)
                """, contractId, tenantId, "C-469-" + contractId, UUID.randomUUID());
    }
}
