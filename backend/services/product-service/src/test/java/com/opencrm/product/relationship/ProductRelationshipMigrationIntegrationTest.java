package com.opencrm.product.relationship;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateEligibilityRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateRelationshipRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.DisputeAuditResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.OpenDisputeRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductRelationshipResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ResolveDisputeRequest;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.web.EntraRoleAuthorities;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-576 + DRG-599 Docker PostgreSQL 16 integration test:
 * <ul>
 *   <li>Flyway V1..V1_16 migration + Hibernate {@code ddl-auto=validate} on {@code product} schema</li>
 *   <li>DB CHECK constraints (invalid type, lifecycle/dispute status, self-link, date range) & unique version index</li>
 *   <li>Append-only trigger {@code trg_product_rel_dispute_audit_immutable} rejecting UPDATE and DELETE (SQLSTATE 42501)</li>
 *   <li>Full end-to-end dispute open, {@code REQUIRES_NEW} {@code RESOLVE_REFUSED} audit persistence across outer tx rollback,
 *       Admin resolution, and internal allowed-transitions evaluation</li>
 *   <li>Manual non-cascading rollback ({@code V1_16__revert_product_relationships_and_disputes.sql}) removing version 1.16
 *       and clean Flyway re-migration</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductRelationshipMigrationIntegrationTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));
    }

    private static AnnotationConfigApplicationContext appContext;
    private static JdbcTemplate jdbc;
    private static ProductRelationshipService service;

    @Configuration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackages = "com.opencrm.product.relationship")
    static class JpaConfig {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
            bean.setDataSource(dataSource);
            bean.setPackagesToScan("com.opencrm.product.relationship", "com.opencrm.common.entity");
            bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            bean.setJpaPropertyMap(Map.of(
                    "hibernate.hbm2ddl.auto", "validate",
                    "hibernate.default_schema", "product"));
            return bean;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory emf) {
            return new JpaTransactionManager(emf);
        }

        @Bean
        CurrentActor currentActor() {
            return new CurrentActor("service:product-service", false);
        }

        @Bean
        DisputeAuditWriter disputeAuditWriter(ProductRelationshipDisputeAuditRepository auditRepository) {
            return new DisputeAuditWriter(auditRepository);
        }

        @Bean
        ProductRelationshipService productRelationshipService(
                ProductRelationshipRepository relationshipRepository,
                ProductEligibilityRepository eligibilityRepository,
                ProductRelationshipDisputeAuditRepository auditRepository,
                DisputeAuditWriter disputeAuditWriter,
                org.springframework.beans.factory.ObjectProvider<CurrentActor> currentActorProvider) {
            return new ProductRelationshipService(
                    relationshipRepository,
                    eligibilityRepository,
                    auditRepository,
                    disputeAuditWriter,
                    currentActorProvider);
        }
    }

    @BeforeAll
    static void migrateAndStartContext() {
        flyway().migrate();
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);

        appContext = new AnnotationConfigApplicationContext(JpaConfig.class);
        service = appContext.getBean(ProductRelationshipService.class);
    }

    @AfterAll
    static void closeContext() {
        if (appContext != null) {
            appContext.close();
        }
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private static Flyway flyway() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.16")
                .load();
    }

    @Test
    @Order(1)
    void databaseCheckConstraintsAndUniqueIndexHold() {
        // Invalid relationship_type
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, effective_from) "
                        + "VALUES (?, ?, 'SKU-1', 'SKU-2', 'INVALID_TYPE', 1, '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_product_relationships_type");

        // Self-link refused
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, effective_from) "
                        + "VALUES (?, ?, 'SKU-SAME', 'SKU-SAME', 'UPGRADE', 1, '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_product_relationships_no_self_link");

        // Invalid lifecycle_status
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, lifecycle_status, effective_from) "
                        + "VALUES (?, ?, 'SKU-1', 'SKU-2', 'UPGRADE', 1, 'BOGUS', '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_product_relationships_lifecycle_status");

        // Invalid dispute_status
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, dispute_status, effective_from) "
                        + "VALUES (?, ?, 'SKU-1', 'SKU-2', 'UPGRADE', 1, 'BOGUS', '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_product_relationships_dispute_status");

        // effective_to < effective_from refused
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, effective_from, effective_to) "
                        + "VALUES (?, ?, 'SKU-1', 'SKU-2', 'UPGRADE', 1, '2026-06-01', '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_product_relationships_effective_dates");

        // Duplicate (tenant, source_sku, target_sku, relationship_type, relationship_version) refused
        jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, effective_from) "
                        + "VALUES (?, ?, 'SKU-DUP-1', 'SKU-DUP-2', 'SWAP', 1, '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.product_relationships(uuid, tenant_id, source_sku, target_sku, "
                        + "relationship_type, relationship_version, effective_from) "
                        + "VALUES (?, ?, 'SKU-DUP-1', 'SKU-DUP-2', 'SWAP', 1, '2026-01-01')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("uq_product_relationships_version");
    }

    @Test
    @Order(2)
    void endToEndDisputeRequiresNewRefusedAuditAppendOnlyTriggerAndAllowedTransitions() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate evalDate = LocalDate.of(2026, 6, 15);

        // 1. Admin creates and activates relationship + eligibility
        authenticateAs("admin-oid", TENANT_A, "Admin");
        ProductRelationshipResponse created = service.createRelationship(new CreateRelationshipRequest(
                "SKU-PRO", "SKU-ENT", ProductRelationshipType.UPGRADE, null,
                start, LocalDate.of(2026, 12, 31), "cat-2026.1", "{\"ratio\":1}"));
        ProductRelationshipResponse active = service.activateRelationship(created.id());
        assertThat(active.lifecycleStatus()).isEqualTo(RelationshipLifecycleStatus.ACTIVE);

        service.createEligibility(new CreateEligibilityRequest(
                "SKU-PRO", LifecycleAction.UPGRADE, true, start, null, null, "cat-2026.1"));

        // Verify list queries work with null optional filters on real PostgreSQL 16
        assertThat(service.listRelationships(null, null)).isNotEmpty();
        assertThat(service.listEligibility(null, null)).isNotEmpty();

        // 2. Internal allowed-transitions succeeds when ACTIVE
        SecurityContextHolder.clearContext();
        AllowedTransitionResponse beforeDispute = service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-PRO", "SKU-ENT", ProductRelationshipType.UPGRADE, LifecycleAction.UPGRADE, evalDate, 1, TENANT_A));
        assertThat(beforeDispute.allowed()).isTrue();
        assertThat(beforeDispute.applyAllowed()).isTrue();
        assertThat(beforeDispute.holdState()).isEqualTo("NONE");

        // 3. Sales (CPQ.User) opens dispute -> CONTESTED + MAPPING_HOLD
        authenticateAs("sales-oid", TENANT_A, "CPQ.User");
        ProductRelationshipResponse contested = service.openDispute(active.id(),
                new OpenDisputeRequest("Enterprise seat ratio needs review"));
        assertThat(contested.disputeStatus()).isEqualTo(RelationshipDisputeStatus.CONTESTED);

        SecurityContextHolder.clearContext();
        AllowedTransitionResponse whileContested = service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-PRO", "SKU-ENT", ProductRelationshipType.UPGRADE, LifecycleAction.UPGRADE, evalDate, 1, TENANT_A));
        assertThat(whileContested.allowed()).isFalse();
        assertThat(whileContested.applyAllowed()).isFalse();
        assertThat(whileContested.holdState()).isEqualTo("MAPPING_HOLD");
        assertThat(whileContested.refusalReason()).isEqualTo("MAPPING_CONTESTED");

        // 4. Non-Admin (CPQ.User) attempts resolveDispute -> throws 403 DISPUTE_RESOLVE_FORBIDDEN,
        //    outer tx rolls back, AND REQUIRES_NEW RESOLVE_REFUSED audit row IS durably committed!
        authenticateAs("sales-oid", TENANT_A, "CPQ.User");
        assertThatThrownBy(() -> service.resolveDispute(active.id(),
                new ResolveDisputeRequest("Unauthorized resolve attempt")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("DISPUTE_RESOLVE_FORBIDDEN");
                });

        Integer refusedRows = jdbc.queryForObject(
                "SELECT count(*) FROM product.product_relationship_dispute_audit "
                        + "WHERE relationship_id = ? AND event_type = 'RESOLVE_REFUSED'",
                Integer.class, active.id());
        assertThat(refusedRows).isEqualTo(1);

        // 5. Append-only trigger rejects direct SQL UPDATE and DELETE with SQLSTATE 42501
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE product.product_relationship_dispute_audit SET reason = 'tampered' WHERE relationship_id = ?",
                active.id()))
                .rootCause()
                .isInstanceOf(java.sql.SQLException.class)
                .hasMessageContaining("append-only")
                .satisfies(cause -> assertThat(((java.sql.SQLException) cause).getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM product.product_relationship_dispute_audit WHERE relationship_id = ?",
                active.id()))
                .rootCause()
                .isInstanceOf(java.sql.SQLException.class)
                .hasMessageContaining("append-only")
                .satisfies(cause -> assertThat(((java.sql.SQLException) cause).getSQLState()).isEqualTo("42501"));

        // 6. Admin resolves dispute -> CONTESTED -> RESOLVED, audit trail has 3 ordered entries,
        //    and allowed-transitions clears MAPPING_HOLD
        authenticateAs("admin-oid", TENANT_A, "Admin");
        ProductRelationshipResponse resolved = service.resolveDispute(active.id(),
                new ResolveDisputeRequest("Confirmed 1:1 enterprise mapping"));
        assertThat(resolved.disputeStatus()).isEqualTo(RelationshipDisputeStatus.RESOLVED);

        List<DisputeAuditResponse> trail = service.getDisputeAudit(active.id());
        assertThat(trail).extracting(disputeAuditResponse -> disputeAuditResponse.eventType())
                .containsExactly(
                        DisputeAuditEventType.DISPUTE_OPENED,
                        DisputeAuditEventType.RESOLVE_REFUSED,
                        DisputeAuditEventType.DISPUTE_RESOLVED);

        SecurityContextHolder.clearContext();
        AllowedTransitionResponse afterResolve = service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-PRO", "SKU-ENT", ProductRelationshipType.UPGRADE, LifecycleAction.UPGRADE, evalDate, 1, TENANT_A));
        assertThat(afterResolve.allowed()).isTrue();
        assertThat(afterResolve.applyAllowed()).isTrue();
        assertThat(afterResolve.holdState()).isEqualTo("NONE");
        assertThat(afterResolve.disputeStatus()).isEqualTo(RelationshipDisputeStatus.RESOLVED);
    }

    @Test
    @Order(3)
    void manualNonCascadeRollbackAndCleanRemigrationSucceed() throws Exception {
        Path rollbackFile = Path.of("src/main/resources/db/rollback/V1_16__revert_product_relationships_and_disputes.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        // Execute manual non-CASCADE rollback script
        jdbc.execute(rollbackSql);

        // Version 1.16 removed from flyway_schema_history and all 3 tables dropped
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.16'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'product' "
                        + "AND table_name IN ('product_relationships', 'product_eligibility', 'product_relationship_dispute_audit')",
                Integer.class)).isZero();

        // Re-migrate cleanly with Flyway and confirm version 1.16 + all 3 tables return
        var result = flyway().migrate();
        assertThat(result.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.16'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'product' "
                        + "AND table_name IN ('product_relationships', 'product_eligibility', 'product_relationship_dispute_audit')",
                Integer.class)).isEqualTo(3);
    }

    private static void authenticateAs(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("token-" + oid)
                .header("alg", "RS256")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .claim("scp", "api.access")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, oid));
    }
}
