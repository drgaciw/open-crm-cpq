package com.opencrm.product.eligibility;

import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CreateRuleRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.PriorEligibilityAssertion;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityRequest;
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
 * DRG-422 (V1_17) Docker PostgreSQL 16 integration test:
 * <ul>
 *   <li>Flyway V1..V1_17 migration pinned to {@code .target("1.17")} + Hibernate {@code ddl-auto=validate}</li>
 *   <li>DB CHECK constraints (verdict, policy_version, effective date range)</li>
 *   <li>End-to-end A1.1/A1.2 scoped eligibility evaluation, re-evaluation after assignment change, and tenant isolation</li>
 *   <li>Single-transaction non-CASCADE rollback ({@code V1_17__drop_scoped_eligibility_rules.sql}) and clean
 *       {@code .target("1.17")} Flyway re-migration</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScopedEligibilityMigrationIntegrationTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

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
    private static ScopedEligibilityService service;
    private static ProductRepository productRepository;

    @Configuration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackages = {"com.opencrm.product.eligibility", "com.opencrm.product.catalog"})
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
            bean.setPackagesToScan("com.opencrm.product.eligibility", "com.opencrm.product.catalog", "com.opencrm.common.entity");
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
        ScopedEligibilityService scopedEligibilityService(
                ScopedEligibilityRuleRepository ruleRepository,
                ProductRepository productRepository) {
            return new ScopedEligibilityService(ruleRepository, productRepository);
        }
    }

    @BeforeAll
    static void migrateAndStartContext() {
        flywayTarget117().migrate();
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);

        appContext = new AnnotationConfigApplicationContext(JpaConfig.class);
        service = appContext.getBean(ScopedEligibilityService.class);
        productRepository = appContext.getBean(ProductRepository.class);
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

    private static Flyway flywayTarget117() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.17")
                .load();
    }

    @Test
    @Order(1)
    void checkConstraintsRejectInvalidVerdictPolicyVersionAndDateRange() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.scoped_eligibility_rules(uuid, tenant_id, product_id, verdict, effective_from, reason_code) "
                        + "VALUES (?, ?, 1, 'MAYBE', '2026-01-01', 'ELIGIBLE')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_scoped_eligibility_verdict");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.scoped_eligibility_rules(uuid, tenant_id, product_id, verdict, effective_from, effective_to, reason_code) "
                        + "VALUES (?, ?, 1, 'ELIGIBLE', '2026-06-01', '2026-01-01', 'ELIGIBLE')",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_scoped_eligibility_effective_dates");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO product.scoped_eligibility_rules(uuid, tenant_id, product_id, verdict, effective_from, reason_code, policy_version) "
                        + "VALUES (?, ?, 1, 'ELIGIBLE', '2026-01-01', 'ELIGIBLE', 0)",
                UUID.randomUUID().toString(), TENANT_A))
                .hasMessageContaining("chk_scoped_eligibility_policy_version");
    }

    @Test
    @Order(2)
    void endToEndScopedEligibilityEvaluationReEvaluationAndTenantIsolationOnPostgres16() {
        Product offer = productRepository.save(Product.builder()
                .sku("SKU-DRG-422-1")
                .name("DRG-422 Scoped Offer")
                .productType(ProductType.SAAS_SEAT_NAMED)
                .category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE)
                .tenantId(TENANT_A)
                .build());

        LocalDate asOf = LocalDate.of(2026, 6, 15);
        authenticateAs("admin-a", TENANT_A, "Admin");
        service.createRule(new CreateRuleRequest(
                offer.getId(), null, "ENTERPRISE", null, "DIRECT", "NEW_BUSINESS", "2026.2",
                EligibilityVerdict.ELIGIBLE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                EligibilityReasonCode.ELIGIBLE, 1));

        // Tenant A evaluates ELIGIBLE
        authenticateAs("rep-a", TENANT_A, "CPQ.User");
        var initial = service.evaluate(new EvaluateEligibilityRequest(
                List.of(offer.getId()), "ACCT-1", "ENTERPRISE", "EMEA", "DIRECT", "NEW_BUSINESS", "2026.2", asOf, null));
        assertThat(initial.results()).hasSize(1);
        assertThat(initial.results().get(0).verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);
        String initialRevision = initial.results().get(0).eligibilityRevision();

        // Tenant B cannot see Tenant A's product or rules
        authenticateAs("rep-b", TENANT_B, "CPQ.User");
        var crossTenant = service.evaluate(new EvaluateEligibilityRequest(
                List.of(offer.getId()), "ACCT-1", "ENTERPRISE", "EMEA", "DIRECT", "NEW_BUSINESS", "2026.2", asOf, null));
        assertThat(crossTenant.results().get(0).verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(crossTenant.results().get(0).reasonCode()).isEqualTo(EligibilityReasonCode.PRODUCT_NOT_SELLABLE);

        // Tenant A Admin adds EMEA restriction -> A1.2 re-evaluation returns INELIGIBLE (REGION_RESTRICTED)
        authenticateAs("admin-a", TENANT_A, "Admin");
        service.createRule(new CreateRuleRequest(
                offer.getId(), null, null, "EMEA", null, null, null,
                EligibilityVerdict.INELIGIBLE, LocalDate.of(2026, 6, 1), null,
                EligibilityReasonCode.REGION_RESTRICTED, 2));

        authenticateAs("rep-a", TENANT_A, "CPQ.User");
        var rechecked = service.reEvaluate(new ReEvaluateEligibilityRequest(
                List.of(new PriorEligibilityAssertion(offer.getId(), initialRevision)),
                "ACCT-1", "ENTERPRISE", "EMEA", "DIRECT", "NEW_BUSINESS", "2026.2", asOf, null));
        assertThat(rechecked.results()).hasSize(1);
        assertThat(rechecked.results().get(0).verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(rechecked.results().get(0).reasonCode()).isEqualTo(EligibilityReasonCode.REGION_RESTRICTED);
        assertThat(rechecked.results().get(0).assignmentChanged()).isTrue();
        assertThat(rechecked.results().get(0).currentEligibilityRevision()).isNotEqualTo(initialRevision);
    }

    @Test
    @Order(3)
    void manualNonCascadeRollbackAndCleanRemigrationTarget117Succeed() throws Exception {
        Path rollbackFile = Path.of("src/main/resources/db/rollback/V1_17__drop_scoped_eligibility_rules.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        jdbc.execute(rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.17'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'product' AND table_name = 'scoped_eligibility_rules'",
                Integer.class)).isZero();

        var remigrated = flywayTarget117().migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.17'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'product' AND table_name = 'scoped_eligibility_rules'",
                Integer.class)).isEqualTo(1);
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
