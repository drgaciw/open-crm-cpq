package com.opencrm.audit;

import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The hash chain must still verify once the rows have been read back from PostgreSQL, whose TIMESTAMPTZ keeps
 * microseconds. Deliberately not {@code @Transactional}: each service call commits in its own persistence context,
 * so verification sees what the database stored rather than the instances that were appended.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = AuditChainRoundTripIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=create")
class AuditChainRoundTripIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private AuditTrailService service;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTrail() {
        jdbc.execute("TRUNCATE audit_entries");
    }

    @Test
    void chainVerifiesAfterReloadWhenTheCallerSuppliesNanosecondPrecision() {
        // The trailing 789ns would be rounded up by PostgreSQL, not cut off.
        Instant supplied = Instant.parse("2026-01-01T00:00:00.123456789Z");

        AuditEntryDto first = append("1", supplied);
        append("2", supplied);

        assertThat(service.verifyChainIntegrity()).isEqualTo(ChainIntegrityResult.intact(2));
        assertThat(storedOccurredAt(first)).isEqualTo(first.getOccurredAt())
                .isEqualTo(Instant.parse("2026-01-01T00:00:00.123456Z"));
    }

    @Test
    void chainVerifiesAfterReloadWhenOccurredAtIsDefaulted() {
        // Several rows: a single Instant.now() can happen to fall on a whole microsecond.
        List<AuditEntryDto> appended = IntStream.range(0, 20)
                .mapToObj(i -> append(String.valueOf(i), null))
                .toList();

        assertThat(service.verifyChainIntegrity()).isEqualTo(ChainIntegrityResult.intact(20));
        assertThat(appended).allSatisfy(entry -> assertThat(storedOccurredAt(entry)).isEqualTo(entry.getOccurredAt()));
    }

    private AuditEntryDto append(String aggregateId, Instant occurredAt) {
        return service.append(new AppendAuditEntryCommand(
                "tenant-1", "Quote", aggregateId, "user:abc", "QuoteEvaluated", "{}", occurredAt));
    }

    private Instant storedOccurredAt(AuditEntryDto entry) {
        return jdbc.queryForObject("SELECT occurred_at FROM audit_entries WHERE entry_hash = ?",
                OffsetDateTime.class, entry.getEntryHash()).toInstant();
    }
}
