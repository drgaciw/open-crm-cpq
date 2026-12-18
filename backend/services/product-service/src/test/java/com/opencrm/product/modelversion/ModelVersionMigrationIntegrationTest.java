package com.opencrm.product.modelversion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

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
 * DRG-314: V1_15 on real Postgres. Hibernate {@code validate} checks the entities against the migrated schema; the
 * real repositories and service run the create / tag / activate / get-active flow with the real outbox; the
 * database itself refuses UPDATE and DELETE (immutable content hash), a duplicate label and a duplicate content
 * hash; and two racing writers leave exactly one row (C18).
 */
@Tag("integration")
@Testcontainers
class ModelVersionMigrationIntegrationTest {

    private static final String HASH_A = "sha256:" + "a".repeat(64);
    private static final String HASH_B = "sha256:" + "b".repeat(64);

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
        bean.setPackagesToScan("com.opencrm.product.modelversion", "com.opencrm.common.entity",
                "com.opencrm.common.event");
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

    private static RecordModelVersionCommand command(String key, String hash, String tag, List<ChangeItem> changes) {
        return new RecordModelVersionCommand(ArtefactType.CATALOG, key, "owner-1", hash, tag, changes, null);
    }

    @Test
    void createTagActivateAndGetActiveRunAgainstTheRealSchemaWithAnOutboxRow() {
        try (EntityManager em = factory.createEntityManager()) {
            JpaRepositoryFactory repos = new JpaRepositoryFactory(em);
            // JPA auditing is not wired in this harness, so the real outbox repository gets created_at stamped here.
            OutboxEventRepository realOutbox = repos.getRepository(OutboxEventRepository.class);
            OutboxEventRepository outboxRepo = org.mockito.Mockito.mock(OutboxEventRepository.class);
            org.mockito.Mockito.when(outboxRepo.save(org.mockito.ArgumentMatchers.any(OutboxEvent.class)))
                    .thenAnswer(call -> {
                        OutboxEvent row = call.getArgument(0);
                        row.setCreatedAt(java.time.Instant.now());
                        return realOutbox.save(row);
                    });
            OutboxEventPublisher outbox = new OutboxEventPublisher(outboxRepo,
                    new ObjectMapper().registerModule(new JavaTimeModule()),
                    new DefaultListableBeanFactory().getBeanProvider(com.opencrm.common.event.EventActorResolver.class));
            ModelVersionService service = new ModelVersionService(
                    repos.getRepository(ModelVersionRepository.class),
                    repos.getRepository(ModelVersionTagRepository.class),
                    repos.getRepository(ModelVersionActivationRepository.class), outbox);

            em.getTransaction().begin();
            // No security context here, so the caller's tenant is the null bucket; record() takes an explicit one.
            ModelVersionDto created = service.record(null, command("it-flow", HASH_A, "v1", List.of()));
            ModelVersionDto duplicate = service.record(null, command("it-flow", HASH_A, "v9", List.of()));
            ModelVersionDto second = service.record(null, command("it-flow", HASH_B, "v2",
                    List.of(new ChangeItem("SKU-1", ChangeKind.CHANGED))));
            service.tag(second.versionId(), "stable");
            em.getTransaction().commit();

            assertThat(duplicate.versionId()).isEqualTo(created.versionId());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM product.model_versions WHERE artefact_key = 'it-flow'",
                    Integer.class)).isEqualTo(2);
            // One ModelVersionCreated outbox row per created version; the duplicate emitted none.
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM product.outbox_events WHERE topic = 'cpq.model-version.created' "
                            + "AND payload LIKE '%it-flow%'", Integer.class)).isEqualTo(2);

            em.getTransaction().begin();
            assertThatThrownBy(() -> service.getActive(ArtefactType.CATALOG, "it-flow", "production"))
                    .isInstanceOf(ResourceNotFoundException.class);
            service.activate(created.versionId(), "production");
            service.activate(second.versionId(), "production");
            em.getTransaction().commit();

            ActiveVersionDto active = service.getActive(ArtefactType.CATALOG, "it-flow", "production");
            assertThat(active.version().versionId()).isEqualTo(second.versionId());
            assertThat(active.version().tags()).containsExactly("v2", "stable");
            assertThat(active.version().changeSet()).containsExactly(new ChangeItem("SKU-1", ChangeKind.CHANGED));
            // The earlier activation stays as history.
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM product.model_version_activations WHERE artefact_key = 'it-flow'",
                    Integer.class)).isEqualTo(2);
        }
    }

    @Test
    void aVersionOfAnotherTenantIsInvisibleToTheNullBucketAtTheDatabaseLevel() {
        try (EntityManager em = factory.createEntityManager()) {
            ModelVersionRepository versions = new JpaRepositoryFactory(em).getRepository(ModelVersionRepository.class);
            String uuid = insertVersion("tenant-a", "it-tenant", HASH_A, "v1");

            assertThat(versions.findOwned(uuid, "tenant-a")).isPresent();
            assertThat(versions.findOwned(uuid, "tenant-b")).isEmpty();
            assertThat(versions.findOwned(uuid, null)).isEmpty();
            assertThat(versions.findByContent("tenant-b", ArtefactType.CATALOG, "it-tenant", HASH_A)).isEmpty();
            assertThat(versions.existsForArtefact("tenant-a", ArtefactType.CATALOG, "it-tenant")).isTrue();
            assertThat(versions.existsForArtefact("tenant-b", ArtefactType.CATALOG, "it-tenant")).isFalse();
        }
    }

    @Test
    void theDatabaseRefusesToChangeOrDeleteAVersionTagOrActivation() {
        String uuid = insertVersion("tenant-i", "it-immutable", HASH_A, "v1");
        jdbc.update("INSERT INTO product.model_version_tags(uuid, model_version_id, tenant_id, artefact_type, "
                + "artefact_key, tag) SELECT ?, id, 'tenant-i', 'CATALOG', 'it-immutable', 'v1' "
                + "FROM product.model_versions WHERE uuid = ?", UUID.randomUUID().toString(), uuid);
        jdbc.update("INSERT INTO product.model_version_activations(uuid, model_version_id, tenant_id, artefact_type, "
                + "artefact_key, environment, activated_at) SELECT ?, id, 'tenant-i', 'CATALOG', 'it-immutable', "
                + "'production', now() FROM product.model_versions WHERE uuid = ?", UUID.randomUUID().toString(), uuid);

        assertThatThrownBy(() -> jdbc.update("UPDATE product.model_versions SET content_hash = ? WHERE uuid = ?",
                HASH_B, uuid)).hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE product.model_versions SET is_deleted = true WHERE uuid = ?",
                uuid)).hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM product.model_versions WHERE uuid = ?", uuid))
                .hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE product.model_version_tags SET tag = 'moved' "
                + "WHERE artefact_key = 'it-immutable'")).hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM product.model_version_tags "
                + "WHERE artefact_key = 'it-immutable'")).hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE product.model_version_activations SET environment = 'staging' "
                + "WHERE artefact_key = 'it-immutable'")).hasMessageContaining("insert-only");
        assertThat(jdbc.queryForObject("SELECT content_hash FROM product.model_versions WHERE uuid = ?",
                String.class, uuid)).isEqualTo(HASH_A);
    }

    @Test
    void formatChecksAndUniqueIndexesHold() {
        insertVersion("tenant-u", "it-unique", HASH_A, "v1");
        // Same content for the same artefact and tenant, in the tenant bucket or the null bucket alike.
        assertThatThrownBy(() -> insertVersion("tenant-u", "it-unique", HASH_A, "v2"))
                .hasMessageContaining("uq_model_versions_content");
        insertVersion(null, "it-unique", HASH_A, "v1");
        assertThatThrownBy(() -> insertVersion(null, "it-unique", HASH_A, "v2"))
                .hasMessageContaining("uq_model_versions_content");
        // Other tenant, other artefact: allowed.
        insertVersion("tenant-v", "it-unique", HASH_A, "v1");
        insertVersion("tenant-u", "it-unique-2", HASH_A, "v1");

        assertThatThrownBy(() -> insertVersion("tenant-u", "it-unique", "sha256:XYZ", "v3"))
                .hasMessageContaining("chk_model_versions_content_hash");
        assertThatThrownBy(() -> insertVersion("tenant-u", "it-unique", HASH_B, "bad tag"))
                .hasMessageContaining("chk_model_versions_version_tag");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO product.model_versions(uuid, tenant_id, artefact_type, "
                + "artefact_key, owner_version_ref, content_hash, version_tag, change_set) "
                + "VALUES (?, 't', 'NOT_A_TYPE', 'k', 'r', ?, 'v1', '[]')", UUID.randomUUID().toString(), HASH_B))
                .hasMessageContaining("chk_model_versions_artefact_type");
    }

    /** C18: two writers racing on one label or one content hash leave exactly one row; the loser writes nothing. */
    @Test
    void concurrentWritersOfTheSameContentLeaveOneRow() throws Exception {
        assertThat(race(() -> insertVersion("tenant-r", "it-race", HASH_A, "v-" + UUID.randomUUID())))
                .as("rows written by two racing writers of the same content hash").isEqualTo(1);
        String uuid = jdbc.queryForObject("SELECT uuid FROM product.model_versions WHERE artefact_key = 'it-race'",
                String.class);
        jdbc.update("INSERT INTO product.model_version_tags(uuid, model_version_id, tenant_id, artefact_type, "
                + "artefact_key, tag) SELECT ?, id, 'tenant-r', 'CATALOG', 'it-race', 'v1' "
                + "FROM product.model_versions WHERE uuid = ?", UUID.randomUUID().toString(), uuid);
        assertThat(race(() -> jdbc.update("INSERT INTO product.model_version_tags(uuid, model_version_id, tenant_id, "
                + "artefact_type, artefact_key, tag) SELECT ?, id, 'tenant-r', 'CATALOG', 'it-race', 'stable' "
                + "FROM product.model_versions WHERE uuid = ?", UUID.randomUUID().toString(), uuid)))
                .as("rows written by two racing writers of the same label").isEqualTo(1);
    }

    private static int race(Runnable write) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Boolean>> writers = List.of(() -> attempt(start, write), () -> attempt(start, write));
            List<Future<Boolean>> results = writers.stream().map(pool::submit).toList();
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    winners++;
                }
            }
            return winners;
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean attempt(CountDownLatch start, Runnable write) throws InterruptedException {
        start.await();
        try {
            write.run();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String insertVersion(String tenant, String key, String hash, String tag) {
        String uuid = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO product.model_versions(uuid, tenant_id, artefact_type, artefact_key, "
                + "owner_version_ref, content_hash, version_tag, change_set) "
                + "VALUES (?, ?, 'CATALOG', ?, 'owner-1', ?, ?, '[]')", uuid, tenant, key, hash, tag);
        return uuid;
    }
}
