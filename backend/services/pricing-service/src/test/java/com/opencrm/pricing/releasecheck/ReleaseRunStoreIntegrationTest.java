package com.opencrm.pricing.releasecheck;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
class ReleaseRunStoreIntegrationTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void ac3_migrationRollsBackOnlyWhenEmptyAndVerdictsSurviveRestartAndSupersession() throws Exception {
        var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(ds).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").target("24.6").load();
        flyway.migrate();
        var rollback = new ClassPathResource("db/rollback/V24_6__drop_release_check_runs.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            statement.execute(rollback);
        }
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);

        var store = new JdbcReleaseRunStore(new JdbcTemplate(ds));
        var id = UUID.randomUUID();
        var digest = "a".repeat(64);
        var evidence = "{\"net\":80.00}";
        store.begin("a", id, "book", "author", "{}");
        assertThat(store.find("a", id).orElseThrow().hold()).isTrue();
        assertThat(store.complete("b", id, evidence, digest, true)).isFalse();
        assertThat(store.complete("a", id, evidence, digest, true)).isTrue();
        assertThat(store.complete("a", id, "{}", digest, false)).isFalse();
        assertThat(store.find("b", id)).isEmpty();
        assertThat(store.review("b", id, digest, "finance", "wrong tenant")).isFalse();
        assertThat(store.review("a", id, digest, "author", "self")).isFalse();
        assertThat(store.review("a", id, "b".repeat(64), "finance", "wrong run")).isFalse();
        assertThat(store.review("a", id, digest, "finance", "intentional")).isTrue();
        assertThat(store.review("a", id, digest, "other", "overwrite")).isFalse();

        var restarted = new JdbcReleaseRunStore(new JdbcTemplate(ds));
        restarted.begin("b", UUID.randomUUID(), "book", "author", "{}");
        assertThat(restarted.find("a", id)).contains(new ReleaseRunStore.Entry(
                "author", "{}", evidence, digest, true, false, "finance", "intentional"));
        var next = UUID.randomUUID();
        restarted.begin("a", next, "book", "author", "{}");
        assertThat(restarted.find("a", id)).contains(new ReleaseRunStore.Entry(
                "author", "{}", evidence, digest, false, true, "finance", "intentional"));
        assertThat(restarted.complete("a", next, evidence, digest, true)).isTrue();
        var slow = UUID.randomUUID();
        restarted.begin("a", slow, "book", "author", "{}");
        assertThat(store.review("a", next, digest, "finance", "late")).isFalse();
        restarted.begin("a", UUID.randomUUID(), "book", "author", "{}");
        assertThat(store.complete("a", slow, evidence, digest, false)).isFalse();
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute(rollback))
                    .isInstanceOf(SQLException.class).hasMessageContaining("release_check_runs is not empty");
        }
        flyway.validate();
        assertThat(store.find("a", id)).isPresent();
    }
}
