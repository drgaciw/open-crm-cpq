package com.opencrm.product.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * DRG-493 / BC-15-01: V1_13 product_classifications. One current ClassificationRecord per product, tied to an
 * existing product, with the code formats enforced by the database as well as the API.
 */
@Tag("integration")
@Testcontainers
class ProductClassificationMigrationIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024).withMemorySwap(256L * 1024 * 1024).withNanoCPUs(1_000_000_000L));
    }

    @BeforeEach
    void freshCatalog() {
        migrations().clean();
        migrations().migrate();
    }

    @Test
    void storesOneClassificationForAProduct() throws Exception {
        long productId = insertProduct("tenant-a");
        insertClassification(productId, "tenant-a", "5D002", "8523490000", "US");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void secondClassificationForTheSameProductIsRejected() throws Exception {
        long productId = insertProduct("tenant-a");
        insertClassification(productId, "tenant-a", "EAR99", "852349", "US");
        assertSqlState(() -> insertClassification(productId, "tenant-a", "5D002", "852349", "US"), "23505");
    }

    @Test
    void classificationOfAMissingProductIsRejected() {
        assertSqlState(() -> insertClassification(987654L, "tenant-a", "EAR99", "852349", "US"), "23503");
    }

    @Test
    void malformedCodesAreRejected() throws Exception {
        long productId = insertProduct("tenant-a");
        assertSqlState(() -> insertClassification(productId, "tenant-a", "EAR99", "8523", "US"), "23514");
        assertSqlState(() -> insertClassification(productId, "tenant-a", "EAR99", "852349", "us"), "23514");
        assertSqlState(() -> insertClassification(productId, "tenant-a", "5Z002", "852349", "US"), "23514");
    }

    private interface SqlAction {
        void run() throws SQLException;
    }

    private static void assertSqlState(SqlAction action, String sqlState) {
        assertThatThrownBy(action::run)
                .isInstanceOf(SQLException.class)
                .extracting(error -> ((SQLException) error).getSQLState())
                .isEqualTo(sqlState);
    }

    private static Flyway migrations() {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product").defaultSchema("product").locations("classpath:db/migration").cleanDisabled(false)
                .load();
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static long insertProduct(String tenantId) throws SQLException {
        try (Connection connection = connection(); var statement = connection.prepareStatement(
                "INSERT INTO product.products(uuid,sku,name,product_type,category,status,tenant_id) "
                        + "VALUES(?,?,?,'CUSTOM','SUBSCRIPTION','DRAFT',?) RETURNING id")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, "SKU-" + UUID.randomUUID());
            statement.setString(3, "Synthetic classification test product");
            statement.setString(4, tenantId);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    private static void insertClassification(long productId, String tenantId, String eccn, String hsCode,
                                             String country) throws SQLException {
        try (Connection connection = connection(); var statement = connection.prepareStatement(
                "INSERT INTO product.product_classifications"
                        + "(uuid,product_id,tenant_id,eccn,hs_code,country_of_origin,classified_at,created_at) "
                        + "VALUES(?,?,?,?,?,?,now(),now())")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setLong(2, productId);
            statement.setString(3, tenantId);
            statement.setString(4, eccn);
            statement.setString(5, hsCode);
            statement.setString(6, country);
            statement.executeUpdate();
        }
    }

    private static long count() throws SQLException {
        try (Connection connection = connection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM product.product_classifications")) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
