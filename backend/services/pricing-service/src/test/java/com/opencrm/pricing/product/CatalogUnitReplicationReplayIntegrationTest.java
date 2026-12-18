package com.opencrm.pricing.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.cost.CostBasisImportReport;
import com.opencrm.pricing.cost.CostBasisIngestionService;
import com.opencrm.pricing.cost.CostBasisProperties;
import com.opencrm.pricing.cost.CostBasisRow;
import com.opencrm.pricing.cost.CostBasisRowRepository;
import com.opencrm.pricing.cost.RejectionReason;
import com.opencrm.security.CurrentActor;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-530 (DoD P07): pricing-service's consumer of ProductDefined v1 and ProductRevised v1, on PostgreSQL with the
 * real migration chain (V19 adds the replica columns) and Hibernate {@code ddl-auto=validate}. Re-delivering the same
 * event leaves one identical replica state; an older event delivered after a newer one does not roll the unit back;
 * an event for a product the replica does not hold creates nothing. Then the cost import checks the replicated unit:
 * a different unit is {@code BILLING_UNIT_MISMATCH} and no accepted row is unit-unchecked. Needs Docker.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-530: catalog unit replication on PostgreSQL is idempotent, ordered by event time, and checked on import")
class CatalogUnitReplicationReplayIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    private static final String HEADER =
            "productExternalId,component,billingUnit,unitCost,currency,effectiveFrom,version,approvedBy";

    private JdbcTemplate jdbc;
    private ApplicationContextRunner context;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EntityScan(basePackageClasses = {CostBasisRow.class, PricingProduct.class})
    @EnableJpaRepositories(basePackageClasses = {CostBasisRowRepository.class, PricingProductRepository.class})
    @EnableConfigurationProperties(CostBasisProperties.class)
    @Import({CostBasisIngestionService.class, CatalogUnitReplicationConsumer.class})
    static class Persistence {
        @Bean
        CurrentActor currentActor() {
            return new CurrentActor("service:pricing-service-it", true);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    @BeforeEach
    void migrateAndSeedReplica() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway flyway = Flyway.configure().dataSource(dataSource).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        jdbc = new JdbcTemplate(dataSource);
        for (String id : new String[] {"530", "531"}) {
            jdbc.update("insert into pricing.pricing_products (uuid, external_id, name, product_type)"
                    + " values (?, ?, ?, 'SAAS_SEAT_NAMED')", UUID.randomUUID().toString(), id, id);
        }

        context = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
                        org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration.class,
                        org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(Persistence.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl()
                                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=pricing",
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.default_schema=pricing");
    }

    @Test
    @DisplayName("re-delivery is a no-op, a stale ProductDefined after ProductRevised keeps the newer unit, unknown ids create nothing")
    void replayAndOrdering() {
        context.run(application -> {
            CatalogUnitReplicationConsumer consumer = application.getBean(CatalogUnitReplicationConsumer.class);
            String revised = """
                    {"eventId":"r1","eventType":"ProductRevised","eventVersion":1,"productId":"530","sku":"SKU-530",
                     "unitOfMeasure":"seat","lifecycleState":"ACTIVE","revisedAt":"2026-12-02T10:00:00Z"}""";
            String staleDefined = """
                    {"eventId":"d1","eventType":"ProductDefined","eventVersion":1,"productId":"530","sku":"SKU-530",
                     "name":"Seat","unitOfMeasure":"month","lifecycleState":"DRAFT","definedAt":"2026-12-01T10:00:00Z"}""";

            consumer.handleProductRevised(revised);
            Map<String, Object> first = replica("530");
            consumer.handleProductRevised(revised);
            Map<String, Object> redelivered = replica("530");
            consumer.handleProductDefined(staleDefined);
            Map<String, Object> afterStale = replica("530");
            consumer.handleProductDefined(staleDefined.replace("\"530\"", "\"999\""));

            assertThat(first).containsEntry("unit_of_measure", "seat")
                    .containsEntry("unit_of_measure_as_of", Timestamp.from(Instant.parse("2026-12-02T10:00:00Z")));
            assertThat(redelivered).isEqualTo(first);
            assertThat(afterStale).as("an older event delivered late does not roll the unit back").isEqualTo(first);
            assertThat(jdbc.queryForObject("select count(*) from pricing.pricing_products", Long.class))
                    .as("an event for a product the replica does not hold creates no row").isEqualTo(2L);
        });
    }

    @Test
    @DisplayName("a v1 row whose unit differs from the replicated catalog unit is rejected; unitUnchecked is 0")
    void importChecksReplicatedUnit() {
        context.run(application -> {
            CatalogUnitReplicationConsumer consumer = application.getBean(CatalogUnitReplicationConsumer.class);
            consumer.handleProductDefined("""
                    {"productId":"530","unitOfMeasure":"seat","definedAt":"2026-12-01T10:00:00Z"}""");
            consumer.handleProductDefined("""
                    {"productId":"531","unitOfMeasure":"subscription","definedAt":"2026-12-01T10:00:00Z"}""");

            CostBasisImportReport report = application.getBean(CostBasisIngestionService.class).ingest(HEADER
                    + "\n530,DIRECT,SEAT,1,USD,2026-10-01,1,Finance"
                    + "\n531,DIRECT,seat,1,USD,2026-10-01,1,Finance");

            assertThat(report.audit().inserted()).isEqualTo(1);
            assertThat(report.audit().unitUnchecked()).isZero();
            assertThat(report.rejections()).singleElement().satisfies(rejection -> {
                assertThat(rejection.productExternalId()).isEqualTo("531");
                assertThat(rejection.reason()).isEqualTo(RejectionReason.BILLING_UNIT_MISMATCH);
            });
        });
    }

    private Map<String, Object> replica(String externalId) {
        return jdbc.queryForMap("select unit_of_measure, unit_of_measure_as_of, version from pricing.pricing_products"
                + " where external_id = ?", externalId);
    }
}
