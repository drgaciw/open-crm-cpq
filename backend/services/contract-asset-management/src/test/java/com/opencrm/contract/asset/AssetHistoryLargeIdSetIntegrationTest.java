package com.opencrm.contract.asset;

import com.opencrm.contract.ContractAssetManagementApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-938 PR B: about 70,000 ids reach PostgreSQL in bounded batches and keep today's order. */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class AssetHistoryLargeIdSetIntegrationTest {
    private static final String ACCOUNT = "cust-large-in";
    private static final int ID_COUNT = 70_000;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=contract";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired AssetHistoryProjection projection;
    @Autowired AssetHistoryStore store;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clear() {
        jdbc.update("delete from asset_history");
    }

    @Test
    void seventyThousandIdsAreReadInBoundedBatches() {
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < ID_COUNT; i++) {
            ids.add(String.format("00000000-0000-4000-8000-%012d", i));
        }
        String first = String.format("00000000-0000-4000-8000-%012d", 5);
        String middle = String.format("00000000-0000-4000-8000-%012d", 35_000);
        String last = String.format("00000000-0000-4000-8000-%012d", ID_COUNT - 1);
        projection.apply(fact("e-last", last, AssetHistoryKind.SUPERSEDED, "2026-09-01"));
        projection.apply(fact("e-first", first, AssetHistoryKind.SUPERSEDED, "2026-01-01"));
        projection.apply(fact("e-middle-2", middle, AssetHistoryKind.SUPERSEDED, "2026-05-01"));
        projection.apply(fact("e-middle-1", first, AssetHistoryKind.SUPERSEDED, "2026-05-01"));
        projection.apply(fact("e-other", "not-requested", AssetHistoryKind.SUPERSEDED, "2026-02-01"));

        List<AssetHistoryEntry> account = store.findByAccountIdAndAssetIdIn(ACCOUNT, ids);
        List<AssetHistoryEntry> superseded = store.findByEventTypeAndAssetIdIn(AssetHistoryKind.SUPERSEDED, ids);

        assertThat(account).extracting(entry -> entry.getEventId())
                .containsExactly("e-first", "e-middle-2", "e-middle-1", "e-last");
        assertThat(superseded).extracting(entry -> entry.getEventId())
                .containsExactly("e-first", "e-middle-2", "e-middle-1", "e-last");
    }

    private static AssetHistoryFact fact(String eventId, String assetId, AssetHistoryKind kind, String effective) {
        return new AssetHistoryFact(eventId, kind, assetId, ACCOUNT, LocalDate.parse(effective), null,
                "amd-1", "1", assetId, "ffffffff-ffff-4fff-8fff-ffffffffffff", null, null, null, null);
    }
}
