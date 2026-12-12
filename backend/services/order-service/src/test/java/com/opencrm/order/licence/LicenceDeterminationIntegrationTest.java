package com.opencrm.order.licence;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-495 Export Licence Determination & V1_8 Flyway PostgreSQL 16 IT")
class LicenceDeterminationIntegrationTest {

    private static final Path ROLLBACK_V1_1 = Path.of("src/main/resources/db/rollback/V1_1__drop_orders_schema.sql");
    private static final Path ROLLBACK_V1_2 = Path.of("src/main/resources/db/rollback/V1_2__drop_saga_tables.sql");
    private static final Path ROLLBACK_V1_3 = Path.of("src/main/resources/db/rollback/V1_3__drop_order_tables.sql");
    private static final Path ROLLBACK_V1_4 = Path.of("src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql");
    private static final Path ROLLBACK_V1_5 = Path.of("src/main/resources/db/rollback/V1_5__revert_audit_entries.sql");
    private static final Path ROLLBACK_V1_6 = Path.of("src/main/resources/db/rollback/V1_6__drop_fulfillment_orchestrator.sql");
    private static final Path ROLLBACK_V1_7 = Path.of("src/main/resources/db/rollback/V1_7__drop_change_orders_and_delivery_audit.sql");
    private static final Path ROLLBACK_V1_8 = Path.of("src/main/resources/db/rollback/V1_8__drop_licence_determination.sql");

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
    private LicenceDeterminationRepository licenceRepository;
    @Autowired
    private LicenseDeterminationService licenceService;
    @Autowired
    private QuoteToRevenueSagaEngine sagaEngine;
    @Autowired
    private SagaRepository sagaRepository;

    @Test
    @DisplayName("V1_8 migrate -> non-CASCADE rollback -> re-migrate pinned to .target('1.8') + full chain rollback")
    void v18MigrateRollbackRemigrateAndFullChainRollback() throws Exception {
        String rollbackV18Sql = Files.readString(ROLLBACK_V1_8);
        assertThat(rollbackV18Sql.toUpperCase()).doesNotContain("CASCADE");

        try (var isolated = new PostgreSQLContainer<>("postgres:16-alpine")) {
            isolated.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.8")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(8);
            flyway.validate();
            assertThat(Arrays.stream(flyway.info().applied())
                    .filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion()))
                    .containsExactly("1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8");
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var connection = DriverManager.getConnection(
                    isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).contains("licence_rules", "order_licence_determinations");

                // Non-CASCADE V1_8 rollback reverts cleanly to V1_7
                statement.execute(rollbackV18Sql);
                assertThat(tables(statement)).doesNotContain("licence_rules", "order_licence_determinations");
                assertThat(tables(statement)).contains("delivery_audit_entries");

                // Re-migrate pinned to .target("1.8") cleanly recreates V1_8
                Flyway remigrate = Flyway.configure()
                        .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.8")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(tables(statement)).contains("licence_rules", "order_licence_determinations");

                // Full chain rollback V1_8 -> V1_1 removes orders schema cleanly without CASCADE
                statement.execute(rollbackV18Sql);
                statement.execute(Files.readString(ROLLBACK_V1_7));
                statement.execute(Files.readString(ROLLBACK_V1_6));
                statement.execute(Files.readString(ROLLBACK_V1_5));
                statement.execute(Files.readString(ROLLBACK_V1_4));
                statement.execute(Files.readString(ROLLBACK_V1_3));
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    @DisplayName("End-to-end PG16: rule match persists LICENCE_REQUIRED, pauses saga ON_HOLD EXPORT_LICENCE, and clearance resumes saga")
    void endToEndLicenceHoldAndClearanceOnPostgres16() {
        String tenant = "tenant-pg16-495";
        licenceRepository.saveRule(new LicenceRule(
                UUID.randomUUID(),
                tenant,
                "PG-BIS-5A002",
                "5A002*",
                "ENCRYPTION",
                "CN",
                "GOVERNMENT",
                "BIS_IVL",
                "US_BIS",
                "BIS Individual Validated Licence required for 5A002 government export to CN",
                10,
                true,
                Instant.now()
        ));

        QuoteAcceptedEvent accepted = SagaTestFixtures.quoteAccepted("Q-PG16-495", tenant, false);
        SagaInstance running = sagaEngine.startFromQuoteAccepted(accepted, "evt-pg16-495", "cause-pg16-495");
        UUID orderId = UUID.randomUUID();

        OrderLicenceDetermination determined = licenceService.determineLicense(
                tenant,
                orderId,
                running.id(),
                "CN",
                List.of(new LicenceItem("PROD-ENC", "5A002.a.1", "ENCRYPTION", "GOVERNMENT"))
        );
        assertThat(determined.status()).isEqualTo(LicenceDeterminationStatus.LICENCE_REQUIRED);
        assertThat(determined.matchedRuleCode()).isEqualTo("PG-BIS-5A002");

        SagaInstance held = sagaRepository.findById(running.id()).orElseThrow();
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(SagaHoldReason.EXPORT_LICENCE);

        assertThatThrownBy(() -> licenceService.getLicenseRequirement("other-tenant", orderId))
                .isInstanceOf(LicenceDeterminationNotFoundException.class);

        OrderLicenceDetermination cleared = licenceService.recordLicenceClearance(
                tenant, orderId, "BIS-PG16-2026-01", "user:compliance-1");
        assertThat(cleared.status()).isEqualTo(LicenceDeterminationStatus.CLEARED_BY_LICENCE);
        assertThat(cleared.licenceReference()).isEqualTo("BIS-PG16-2026-01");

        SagaInstance resumed = sagaRepository.findById(running.id()).orElseThrow();
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.holdReason()).isNull();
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
