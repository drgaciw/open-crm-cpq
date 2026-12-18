package com.opencrm.product.categorytree;

import com.opencrm.product.attribute.AttributeDataType;
import com.opencrm.product.attribute.ProductAttribute;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-419: V1_14 on real Postgres. Hibernate {@code validate} checks the new entities against the migrated
 * schema, the tenant query runs for both a named and the null tenant, and the constraints hold.
 */
@Tag("integration")
@Testcontainers
class CategoryTreeMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));
    }

    private static EntityManagerFactory factory;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrateAndValidate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .load()
                .migrate();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);

        LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
        bean.setDataSource(dataSource);
        bean.setPackagesToScan("com.opencrm.product.categorytree", "com.opencrm.product.attribute",
                "com.opencrm.common.entity");
        bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        bean.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.default_schema", "product"));
        bean.afterPropertiesSet();
        factory = bean.getObject();
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    void tenantQueryReturnsOnlyThatTenantsNodesIncludingTheNullBucket() {
        long root = insertNode("tenant-a", null, "A-root");
        insertNode("tenant-a", root, "A-child");
        insertNode("tenant-b", null, "B-root");
        insertNode(null, null, "Unscoped");

        try (EntityManager em = factory.createEntityManager()) {
            CategoryNodeRepository nodes = new JpaRepositoryFactory(em).getRepository(CategoryNodeRepository.class);
            assertThat(nodes.findAllOfTenant("tenant-a")).extracting(categoryNode -> categoryNode.getName())
                    .containsExactly("A-child", "A-root");
            // Other tests share this database, so only the buckets' separation is asserted for the null tenant.
            assertThat(nodes.findAllOfTenant(null)).extracting(categoryNode -> categoryNode.getName())
                    .contains("Unscoped").doesNotContain("A-root", "A-child", "B-root");
        }
    }

    @Test
    void siblingNamesAreUniquePerTenantEvenAtTheRoot() {
        insertNode("tenant-c", null, "Dup");
        insertNode("tenant-d", null, "Dup");
        assertThatThrownBy(() -> insertNode("tenant-c", null, "Dup")).hasMessageContaining("uq_category_node_sibling");
        insertNode(null, null, "NullDup");
        assertThatThrownBy(() -> insertNode(null, null, "NullDup")).hasMessageContaining("uq_category_node_sibling");
    }

    @Test
    void moneyAttributeCanBeStoredAndUnknownTypesStillCannot() {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            ProductAttribute attribute = ProductAttribute.builder()
                    .name("setupFee").dataType(AttributeDataType.MONEY).build();
            attribute.setCreatedAt(Instant.now());
            em.persist(attribute);
            em.getTransaction().commit();
        }
        assertThat(jdbc.queryForList(
                "SELECT data_type FROM product.product_attributes WHERE name = 'setupFee'", String.class))
                .containsExactly("MONEY");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_attributes(uuid, name, data_type) VALUES (?, 'bad', 'CURRENCY')",
                UUID.randomUUID().toString()))
                .hasMessageContaining("chk_product_attributes_data_type");
    }

    /** C18: two writers racing on one product or node leave exactly one live row; the loser writes nothing. */
    @Test
    void concurrentWritesOnTheSameAggregateLeaveOneRow() throws Exception {
        long node = insertNode("tenant-e", null, "Race");
        long product = jdbc.queryForObject(
                "INSERT INTO product.products(uuid, sku, name, product_type, category, status) "
                        + "VALUES (?, 'RACE-1', 'Race', 'CUSTOM', 'ADD_ON', 'DRAFT') RETURNING id",
                Long.class, UUID.randomUUID().toString());

        assertThat(race(() -> insertNode("tenant-e", node, "Child"))).isEqualTo(1);
        assertThat(race(() -> jdbc.update(
                "INSERT INTO product.product_category_assignments(uuid, product_id, category_node_id) "
                        + "VALUES (?, ?, ?)", UUID.randomUUID().toString(), product, node))).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM product.product_category_assignments WHERE product_id = ?",
                Integer.class, product)).isEqualTo(1);
    }

    /** Runs the write on two threads released together and returns how many succeeded. */
    private static int race(Runnable write) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt = () -> {
                start.await();
                try {
                    write.run();
                    return true;
                } catch (DataIntegrityViolationException duplicate) {
                    return false;
                }
            };
            List<Future<Boolean>> results = List.of(pool.submit(attempt), pool.submit(attempt));
            start.countDown();
            int succeeded = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }
            return succeeded;
        }
    }

    private static long insertNode(String tenant, Long parent, String name) {
        return jdbc.queryForObject(
                "INSERT INTO product.product_category_nodes(uuid, tenant_id, parent_id, name) "
                        + "VALUES (?, ?, ?, ?) RETURNING id",
                Long.class, UUID.randomUUID().toString(), tenant, parent, name);
    }
}
