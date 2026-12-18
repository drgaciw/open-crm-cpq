package com.opencrm.order;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.CandidateSkuCheckItem;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.DeliveryModel;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.FulfillmentSkuMapping;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.OrderHandoffLine;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.OrderHandoffOutcome;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.PrePromotionFulfillmentCheckResult;
import com.opencrm.order.handoff.FulfillmentHandoffGateService;
import com.opencrm.order.handoff.FulfillmentHandoffRepository;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventInput;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventType;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationReport;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationStatus;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.VarianceCategory;
import com.opencrm.order.reconciliation.InvoiceReconciliationService;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.persistence.SagaRepository;
import com.opencrm.order.saga.support.SagaTestFixtures;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Tag("docker")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-315 A8.2 & DRG-1062 N6-AC1..AC3: V1_9 Flyway Rollback & PostgreSQL 16 IT")
class SandboxFulfillmentAndReconciliationIntegrationTest {

    private static final Path ROLLBACK_R1_9 = Path.of(
            "src/main/resources/db/rollback/R1_9__sandbox_fulfillment_checks_and_invoice_reconciliation.sql");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=orders";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private FulfillmentHandoffRepository handoffRepository;
    @Autowired
    private FulfillmentHandoffGateService handoffGateService;
    @Autowired
    private InvoiceReconciliationService reconciliationService;
    @Autowired
    private QuoteToRevenueSagaEngine sagaEngine;
    @Autowired
    private SagaRepository sagaRepository;

    @Test
    @DisplayName("V1_9 migrate -> non-CASCADE R1_9 rollback -> re-migrate pinned strictly to .target('1.9')")
    void v19MigrateRollbackRemigratePinnedToTarget19() throws Exception {
        String rollbackSql = Files.readString(ROLLBACK_R1_9);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        try (var isolated = new PostgreSQLContainer<>("postgres:16-alpine")) {
            isolated.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.9")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(9);
            flyway.validate();
            assertThat(Arrays.stream(flyway.info().applied())
                    .filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion()))
                    .containsExactly("1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9");
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var connection = DriverManager.getConnection(
                    isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).contains(
                        "fulfillment_sku_mappings",
                        "fulfillment_handoff_effects",
                        "reconciliation_events");

                // Non-CASCADE R1_9 rollback cleanly reverts V1_9 leaving V1_1..V1_8 intact
                statement.execute(rollbackSql);
                assertThat(tables(statement)).doesNotContain(
                        "fulfillment_sku_mappings",
                        "fulfillment_handoff_effects",
                        "reconciliation_events");
                assertThat(tables(statement)).contains("licence_rules", "order_licence_determinations");

                // Re-migrate pinned strictly to .target("1.9") cleanly recreates V1_9
                Flyway remigrate = Flyway.configure()
                        .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.9")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(tables(statement)).contains(
                        "fulfillment_sku_mappings",
                        "fulfillment_handoff_effects",
                        "reconciliation_events");
            }
        }
    }

    @Test
    @DisplayName("DRG-315 A8.2 on PG16: unmapped SKU blocks pre-promotion & holds order/saga ON_HOLD UNMAPPED_PRODUCT; 3x replay yields 1 effect")
    void endToEndFulfillmentGateAndThreeTimesReplayIdempotencyOnPostgres16() {
        String tenant = "tenant-pg16-a82";

        // 1. Pre-promotion check blocks unmapped sellable SKU
        PrePromotionFulfillmentCheckResult blocked = handoffGateService.verifyPrePromotionMappings(
                tenant, "REL-PG-1",
                List.of(new CandidateSkuCheckItem("SKU-UNMAPPED-SAAS", DeliveryModel.SAAS, true)));
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.failureCode()).isEqualTo(FulfillmentHandoffGateService.FAIL_MISSING_FULFILLMENT_MAPPING);
        assertThat(blocked.missingSkuCodes()).containsExactly("SKU-UNMAPPED-SAAS");

        // 2. Runtime unmapped SKU places saga ON_HOLD UNMAPPED_PRODUCT with zero downstream effects
        QuoteAcceptedEvent accepted = SagaTestFixtures.quoteAccepted("Q-PG16-A82", tenant, false);
        SagaInstance running = sagaEngine.startFromQuoteAccepted(accepted, "evt-pg16-a82", "cause-pg16-a82");
        UUID unmappedOrderId = UUID.randomUUID();

        OrderHandoffOutcome held = handoffGateService.handoffOrder(
                tenant, unmappedOrderId, running.id(),
                List.of(new OrderHandoffLine("SKU-UNMAPPED-SAAS", DeliveryModel.SAAS, "bkey-unmapped-1", "sha256:u1")));
        assertThat(held.held()).isTrue();
        assertThat(held.orderState()).isEqualTo(OrderState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(OrderHoldReason.UNMAPPED_PRODUCT);
        assertThat(held.sagaHoldReason()).isEqualTo(SagaHoldReason.UNMAPPED_PRODUCT);
        assertThat(held.emittedEffects()).isEmpty();
        assertThat(held.newEffectsCreatedCount()).isZero();

        SagaInstance sagaAfterHold = sagaRepository.findById(running.id()).orElseThrow();
        assertThat(sagaAfterHold.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(sagaAfterHold.holdReason()).isEqualTo(SagaHoldReason.UNMAPPED_PRODUCT);

        // 3. Register mapping and replay valid handoff 3x -> strictly 1 stored effect in PG16
        handoffRepository.saveMapping(new FulfillmentSkuMapping(
                UUID.randomUUID(), tenant, "SKU-SAAS-PRO", DeliveryModel.SAAS,
                "SAAS_PROVISIONING", "tpl-saas-pro-v1", true, Instant.now()));

        UUID validOrderId = UUID.randomUUID();
        List<OrderHandoffLine> validLines = List.of(
                new OrderHandoffLine("SKU-SAAS-PRO", DeliveryModel.SAAS, "bkey-order-pg16-1", "sha256:v1"));

        OrderHandoffOutcome first = handoffGateService.handoffOrder(tenant, validOrderId, null, validLines);
        OrderHandoffOutcome second = handoffGateService.handoffOrder(tenant, validOrderId, null, validLines);
        OrderHandoffOutcome third = handoffGateService.handoffOrder(tenant, validOrderId, null, validLines);

        assertThat(first.newEffectsCreatedCount()).isEqualTo(1);
        assertThat(second.newEffectsCreatedCount()).isZero();
        assertThat(third.newEffectsCreatedCount()).isZero();
        assertThat(third.emittedEffects().getFirst().effectId())
                .isEqualTo(first.emittedEffects().getFirst().effectId());
        assertThat(third.emittedEffects().getFirst().replayCount()).isEqualTo(3);
        assertThat(handoffRepository.countEffectsByTargetAndBusinessKey(
                tenant, "SAAS_PROVISIONING", "bkey-order-pg16-1")).isEqualTo(1);
    }

    @Test
    @DisplayName("DRG-1062 N6-AC1..AC3 on PG16: $1000/$1030/+$20 -> $10 unexplained cleared by $10 credit, duplicate & out-of-order replay deterministic")
    void endToEndReconciliationAndOutOfOrderReplayOnPostgres16() {
        String tenant = "tenant-pg16-n6";
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 1, 31);
        LocalDate due = LocalDate.of(2026, 2, 15);
        LocalDate asOf = LocalDate.of(2026, 2, 20);
        Instant ts = Instant.parse("2026-02-01T10:00:00Z");

        String keyForward = "REC-PG16-FWD";
        reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-term-1", keyForward, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", start, end, due, "TERM-PG-1", null, ts), asOf);
        reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-amd-1", keyForward, ReconciliationEventType.AMENDMENT, VarianceCategory.QUANTITY,
                new BigDecimal("20.00"), "USD", start, end, due, "AMD-PG-1", null, ts.plusSeconds(60)), asOf);
        ReconciliationReport openReport = reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-inv-1", keyForward, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1030.00"), "USD", start, end, due, "INV-PG-1", null, ts.plusSeconds(120)), asOf);

        assertThat(openReport.status()).isEqualTo(ReconciliationStatus.VARIANCE_OPEN);
        assertThat(openReport.varianceBreakdown().get(VarianceCategory.QUANTITY)).isEqualByComparingTo("20.00");
        assertThat(openReport.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualByComparingTo("10.00");
        assertThat(openReport.residualAmount()).isEqualByComparingTo("10.00");
        assertThat(openReport.autoCreditIssued()).isFalse();
        assertThat(openReport.acceptedPriceMutated()).isFalse();

        ReconciliationReport cleared = reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-cr-1", keyForward, ReconciliationEventType.CREDIT_MEMO, VarianceCategory.CREDITS,
                new BigDecimal("10.00"), "USD", start, end, due, "CR-PG-1", null, ts.plusSeconds(180)), asOf);
        assertThat(cleared.status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(cleared.residualAmount()).isEqualByComparingTo("0.00");
        assertThat(cleared.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualByComparingTo("0.00");

        // Duplicate replay produces zero change
        ReconciliationReport dupReplay = reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-cr-1", keyForward, ReconciliationEventType.CREDIT_MEMO, VarianceCategory.CREDITS,
                new BigDecimal("10.00"), "USD", start, end, due, "CR-PG-1", null, ts.plusSeconds(180)), asOf);
        assertThat(dupReplay.lastEventDeduplicated()).isTrue();
        assertThat(dupReplay.residualAmount()).isEqualByComparingTo("0.00");

        // Out-of-order replay (credit -> invoice -> amendment -> accepted term) produces identical balances
        String keyReverse = "REC-PG16-REV";
        reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-cr-1", keyReverse, ReconciliationEventType.CREDIT_MEMO, VarianceCategory.CREDITS,
                new BigDecimal("10.00"), "USD", start, end, due, "CR-PG-1", null, ts.plusSeconds(180)), asOf);
        reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-inv-1", keyReverse, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1030.00"), "USD", start, end, due, "INV-PG-1", null, ts.plusSeconds(120)), asOf);
        reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-amd-1", keyReverse, ReconciliationEventType.AMENDMENT, VarianceCategory.QUANTITY,
                new BigDecimal("20.00"), "USD", start, end, due, "AMD-PG-1", null, ts.plusSeconds(60)), asOf);
        ReconciliationReport reverseFinal = reconciliationService.ingestAndReconcile(tenant, new ReconciliationEventInput(
                "evt-term-1", keyReverse, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", start, end, due, "TERM-PG-1", null, ts), asOf);

        assertThat(reverseFinal.status()).isEqualTo(cleared.status());
        assertThat(reverseFinal.residualAmount()).isEqualByComparingTo(cleared.residualAmount());
        assertThat(reverseFinal.varianceBreakdown()).isEqualTo(cleared.varianceBreakdown());
        assertThat(reverseFinal.evidenceLinks()).isEqualTo(cleared.evidenceLinks());
        assertThat(reverseFinal.autoCreditIssued()).isFalse();
        assertThat(reverseFinal.acceptedPriceMutated()).isFalse();
    }

    private static List<String> tables(Statement statement) throws Exception {
        List<String> names = new ArrayList<>();
        try (var rs = statement.executeQuery(
                "select table_name from information_schema.tables where table_schema = 'orders' order by table_name")) {
            while (rs.next()) {
                names.add(rs.getString(1));
            }
        }
        return names;
    }
}
