package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-1007 PostgreSQL 16 proof that an amendment {@code approvalRef} is only accepted when it names a real
 * {@code APPROVED} {@link ApprovalType#CONTRACT_MODIFICATION} row in the caller tenant, bound to the amendment's
 * continuation quote (OQ-560-5 G5-A: {@code quote_id} = continuation quote, {@code approval_ref} = request id),
 * and not superseded, pending or rejected.
 */
@Tag("integration")
@DisplayName("DRG-1007 approvalRef verification against real approval_requests rows (PostgreSQL 16)")
class ApprovalRefVerificationIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-10T12:00:00Z");
    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String CM = "CONTRACT_MODIFICATION";

    private static PostgreSQLContainer<?> postgres;
    private static EntityManagerFactory emf;
    private static TransactionTemplate tx;
    private static ApprovalRequestRepository approvals;
    private static ApprovalRefVerificationService verifier;

    @BeforeAll
    static void database() {
        postgres = new PostgreSQLContainer<>("postgres:16-alpine");
        postgres.start();
        DataSource data = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure()
                .dataSource(data)
                .locations("filesystem:src/main/resources/db/migration")
                .load()
                .migrate();

        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(data);
        factory.setPackagesToScan("com.opencrm.approval.domain", "com.opencrm.common.entity");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.show_sql", "false"));
        factory.afterPropertiesSet();
        emf = factory.getObject();
        tx = new TransactionTemplate(new JpaTransactionManager(emf));
        var entityManager = SharedEntityManagerCreator.createSharedEntityManager(emf);
        approvals = new JpaRepositoryFactory(entityManager).getRepository(ApprovalRequestRepository.class);
        verifier = new ApprovalRefVerificationService(approvals);
    }

    @AfterAll
    static void stop() {
        if (emf != null) {
            emf.close();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Test
    @DisplayName("valid APPROVED CONTRACT_MODIFICATION row on the continuation quote is accepted by uuid, APR-<id> and <id>")
    void validApprovedRowAccepted() {
        ApprovalRequest row = save(TENANT_A, "Q-1007-OK", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.APPROVED, null);

        for (String ref : List.of(row.getUuid(), "APR-" + row.getId(), String.valueOf(row.getId()))) {
            ApprovalRefVerificationDto result = verify(ref, TENANT_A, CM, List.of("Q-1007-OK"));
            assertThat(result.valid()).as(ref).isTrue();
            assertThat(result.status()).as(ref).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
            assertThat(result.approvalId()).as(ref).isEqualTo(row.getId());
            assertThat(result.tenantId()).as(ref).isEqualTo(TENANT_A);
        }
        // Any of the caller's quote identifiers (uuid, numeric id, quote number) may match the stored quote_id.
        assertThat(verify(row.getUuid(), TENANT_A, CM,
                List.of(UUID.randomUUID().toString(), "999999", "q-1007-ok")).status())
                .isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
    }

    @Test
    @DisplayName("unknown, pending, rejected, superseded, wrong quote, wrong tenant and wrong type refs are refused")
    void everyNonMatchingRefRefused() {
        ApprovalRequest pending = save(TENANT_A, "Q-1007-P", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.PENDING, null);
        ApprovalRequest rejected = save(TENANT_A, "Q-1007-R", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.REJECTED, null);
        ApprovalRequest newer = save(TENANT_A, "Q-1007-S", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.PENDING, null);
        ApprovalRequest superseded = save(TENANT_A, "Q-1007-S", ApprovalType.CONTRACT_MODIFICATION,
                ApprovalStatus.SUPERSEDED, newer.getId());
        ApprovalRequest otherQuote = save(TENANT_A, "Q-1007-OTHER", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.APPROVED, null);
        ApprovalRequest otherTenant = save(TENANT_B, "Q-1007-T", ApprovalType.CONTRACT_MODIFICATION, ApprovalStatus.APPROVED, null);
        ApprovalRequest discount = save(TENANT_A, "Q-1007-D", ApprovalType.DISCOUNT, ApprovalStatus.APPROVED, null);

        assertThat(verify("APR-987654321", TENANT_A, CM, List.of("Q-1007-P")))
                .isEqualTo(ApprovalRefVerificationDto.notFound());
        assertThat(verify(UUID.randomUUID().toString(), TENANT_A, CM, List.of("Q-1007-P")))
                .isEqualTo(ApprovalRefVerificationDto.notFound());

        assertRefused(pending, TENANT_A, "Q-1007-P", ApprovalRefVerificationStatus.NOT_APPROVED);
        assertRefused(rejected, TENANT_A, "Q-1007-R", ApprovalRefVerificationStatus.NOT_APPROVED);
        assertRefused(superseded, TENANT_A, "Q-1007-S", ApprovalRefVerificationStatus.SUPERSEDED);
        assertRefused(otherQuote, TENANT_A, "Q-1007-MINE", ApprovalRefVerificationStatus.QUOTE_MISMATCH);
        assertRefused(discount, TENANT_A, "Q-1007-D", ApprovalRefVerificationStatus.WRONG_TYPE);

        ApprovalRefVerificationDto crossTenant = verify(otherTenant.getUuid(), TENANT_A, CM, List.of("Q-1007-T"));
        assertThat(crossTenant).isEqualTo(ApprovalRefVerificationDto.tenantMismatch());
        assertThat(crossTenant.approvalId()).isNull();
        assertThat(crossTenant.tenantId()).isNull();
    }

    private static void assertRefused(ApprovalRequest row, String tenant, String quoteId,
                                      ApprovalRefVerificationStatus expected) {
        ApprovalRefVerificationDto result = verify(row.getUuid(), tenant, CM, List.of(quoteId));
        assertThat(result.valid()).as(expected.name()).isFalse();
        assertThat(result.status()).as(expected.name()).isEqualTo(expected);
    }

    private static ApprovalRefVerificationDto verify(String ref, String tenant, String type, List<String> quoteIds) {
        return tx.execute(status -> verifier.verify(ref, tenant, type, quoteIds));
    }

    private static ApprovalRequest save(String tenantId, String quoteId, ApprovalType type, ApprovalStatus status,
                                        Long supersededBy) {
        return tx.execute(s -> {
            ApprovalRequest request = ApprovalRequest.builder()
                    .tenantId(tenantId)
                    .quoteId(quoteId)
                    .lineId(null)
                    .approvalType(type)
                    .status(status)
                    .requesterId("seller")
                    .approvalTier("SALES_VP")
                    .submittedAt(T0)
                    .supersededBy(supersededBy)
                    // chk_approval_superseded: SUPERSEDED <=> superseded_by and superseded_at are both set
                    .supersededAt(supersededBy == null ? null : T0)
                    .reason("DRG-1007")
                    .build();
            request.setCreatedAt(T0);
            request.setUuid(UUID.randomUUID().toString());
            request.setVersion(0L);
            return approvals.saveAndFlush(request);
        });
    }
}
