package com.opencrm.pricing.contracted;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-436: V17 constraints on contracted_prices and the date lookup, exercised against real PostgreSQL. */
@Tag("integration")
@Testcontainers
class ContractedPriceExclusionIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    private DataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void migrate() {
        dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(dataSource).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    private void insert(String customer, String product, String currency, String price, String from, String to) {
        jdbc.update("""
                INSERT INTO pricing.contracted_prices
                    (uuid, customer_external_id, product_external_id, currency_code, unit_price, valid_from, valid_to)
                VALUES (?, ?, ?, ?, ?::numeric, ?::date, ?::date)
                """,
                UUID.randomUUID().toString(), customer, product, currency, price, from, to);
    }

    private void insert(String from, String to) {
        insert("CUST-1", "SKU-1", "USD", "10", from, to);
    }

    private int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM pricing.contracted_prices", Integer.class);
    }

    private static String cause(Throwable ex) {
        Throwable c = ex;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getMessage() == null ? "" : c.getMessage();
    }

    private void assertRejected(String constraint, Runnable insert) {
        assertThatThrownBy(insert::run).satisfies(ex -> assertThat(cause(ex)).contains(constraint));
    }

    @Test
    void overlappingWindowsAreRejectedIncludingASharedBoundaryDay() {
        insert("2026-01-01", "2026-06-30");

        assertRejected("contracted_prices_no_overlap", () -> insert("2026-03-01", "2026-04-01"));
        assertRejected("contracted_prices_no_overlap", () -> insert("2026-06-30", null));
        assertRejected("contracted_prices_no_overlap", () -> insert("2025-01-01", "2026-01-01"));
    }

    @Test
    void adjacentWindowsAreAllowed() {
        insert("2026-01-01", "2026-06-30");
        insert("2026-07-01", "2026-12-31");
        insert("2025-01-01", "2025-12-31");

        assertThat(count()).isEqualTo(3);
    }

    @Test
    void anOpenEndedWindowBlocksEveryLaterWindow() {
        insert("2026-01-01", null);

        assertRejected("contracted_prices_no_overlap", () -> insert("2099-01-01", "2099-12-31"));
        insert("2025-01-01", "2025-12-31");
        assertThat(count()).isEqualTo(2);
    }

    @Test
    void otherCurrencyProductOrCustomerIsIndependent() {
        insert("2026-01-01", null);
        insert("CUST-1", "SKU-1", "EUR", "10", "2026-01-01", null);
        insert("CUST-1", "SKU-2", "USD", "10", "2026-01-01", null);
        insert("CUST-2", "SKU-1", "USD", "10", "2026-01-01", null);

        assertThat(count()).isEqualTo(4);
    }

    @Test
    void softDeletedRowsAreIgnored() {
        insert("2026-01-01", null);
        jdbc.update("UPDATE pricing.contracted_prices SET is_deleted = true");
        insert("2026-01-01", null);

        assertThat(count()).isEqualTo(2);
    }

    @Test
    void checkConstraintsRejectInvalidRows() {
        assertRejected("contracted_prices_validity_window", () -> insert("2026-02-01", "2026-01-01"));
        assertRejected("contracted_prices_unit_price_non_negative",
                () -> insert("CUST-1", "SKU-1", "USD", "-0.000001", "2026-01-01", null));
        assertRejected("contracted_prices_currency_format",
                () -> insert("CUST-1", "SKU-1", "usd", "10", "2026-01-01", null));
    }

    @Test
    void repositoryDateLookupIsInclusiveAtBothEndsAndSkipsDeletedRows() {
        insert("CUST-1", "SKU-1", "USD", "10.123456", "2026-01-01", "2026-06-30");
        insert("CUST-1", "SKU-1", "USD", "11", "2026-07-01", null);
        insert("CUST-1", "SKU-2", "USD", "99", "2026-01-01", null);
        jdbc.update("UPDATE pricing.contracted_prices SET is_deleted = true WHERE product_external_id = 'SKU-2'");

        withRepository(repository -> {
            assertThat(lookup(repository, "SKU-1", "2025-12-31")).isEmpty();
            assertThat(lookup(repository, "SKU-1", "2026-01-01"))
                    .hasValue(new BigDecimal("10.123456"));
            assertThat(lookup(repository, "SKU-1", "2026-06-30"))
                    .hasValue(new BigDecimal("10.123456"));
            assertThat(lookup(repository, "SKU-1", "2026-07-01")).hasValue(new BigDecimal("11.000000"));
            assertThat(lookup(repository, "SKU-1", "2099-01-01")).hasValue(new BigDecimal("11.000000"));
            assertThat(lookup(repository, "SKU-2", "2026-02-01")).isEmpty();
            assertThat(repository.findLiveByKey("CUST-1", "SKU-1", "USD")).hasSize(2);
        });
    }

    private static Optional<BigDecimal> lookup(ContractedPriceRepository repository, String product, String asOf) {
        return repository.findEffective("CUST-1", product, "USD", LocalDate.parse(asOf))
                .map(contractedPrice -> contractedPrice.getUnitPrice());
    }

    /** Boots Hibernate over the migrated schema with {@code validate}, so the entity mapping is checked too. */
    private void withRepository(Consumer<ContractedPriceRepository> assertions) {
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setPackagesToScan("com.opencrm.pricing.contracted", "com.opencrm.common.entity");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.default_schema", "pricing"));
        factory.afterPropertiesSet();
        try (EntityManagerFactory emf = factory.getObject(); EntityManager entityManager = emf.createEntityManager()) {
            assertions.accept(new JpaRepositoryFactory(entityManager).getRepository(ContractedPriceRepository.class));
        }
    }
}
