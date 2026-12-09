package com.opencrm.audit;

import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.audit.dto.SearchAuditTrailQuery;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SearchAuditTrail against PostgreSQL 16: every filter is optional. A mocked repository cannot catch this,
 * because PostgreSQL rejects a null bind parameter whose type it cannot infer from the query.
 */
@Tag("integration")
class AuditTrailSearchIntegrationTest {

    private static final Instant EARLY = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant MIDDLE = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant LATE = Instant.parse("2026-12-01T00:00:00Z");

    private static PostgreSQLContainer<?> postgres;
    private static EntityManagerFactory emf;
    private static TransactionTemplate tx;
    private static AuditTrailService service;

    @BeforeAll
    static void database() {
        postgres = new PostgreSQLContainer<>("postgres:16-alpine");
        postgres.start();
        DataSource data = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        new ResourceDatabasePopulator(new ClassPathResource("db/audit_entries.sql")).execute(data);

        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(data);
        factory.setPackagesToScan("com.opencrm.audit");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
        factory.afterPropertiesSet();
        emf = factory.getObject();
        tx = new TransactionTemplate(new JpaTransactionManager(emf));
        var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf))
                .getRepository(AuditEntryRepository.class);
        service = new AuditTrailService(repository, Mappers.getMapper(AuditEntryMapper.class));

        append("early", EARLY);
        append("middle", MIDDLE);
        append("late", LATE);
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
    void searchWithNoFiltersReturnsEverythingNewestFirst() {
        assertThat(search(null, null)).containsExactly("late", "middle", "early");
    }

    @Test
    void searchWithOnlyFromIsInclusive() {
        assertThat(search(MIDDLE, null)).containsExactly("late", "middle");
    }

    @Test
    void searchWithOnlyToIsInclusive() {
        assertThat(search(null, MIDDLE)).containsExactly("middle", "early");
    }

    @Test
    void searchWithBothBoundsReturnsTheRange() {
        assertThat(search(MIDDLE, MIDDLE)).containsExactly("middle");
    }

    /** A page smaller than the result forces the derived count query to run with the same null bounds. */
    @Test
    void pagedSearchWithNoBoundsCountsEveryMatch() {
        Page<AuditEntryDto> page = tx.execute(status -> service.search(
                new SearchAuditTrailQuery("tenant-1", "Lead", null, "user:abc", null, null), PageRequest.of(0, 1)));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalElements()).isEqualTo(3);
    }

    private static void append(String aggregateId, Instant occurredAt) {
        tx.execute(status -> service.append(new AppendAuditEntryCommand(
                "tenant-1", "Lead", aggregateId, "user:abc", "CREATE", null, occurredAt)));
    }

    private static List<String> search(Instant from, Instant to) {
        return tx.execute(status -> service.search(
                        new SearchAuditTrailQuery(null, null, null, null, from, to), PageRequest.of(0, 20))
                .map(AuditEntryDto::getAggregateId)
                .getContent());
    }
}
