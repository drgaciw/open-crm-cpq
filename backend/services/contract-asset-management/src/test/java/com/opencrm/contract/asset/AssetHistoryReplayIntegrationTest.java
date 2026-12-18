package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetAmendedEvent;
import com.opencrm.common.event.dto.AssetCreatedEvent;
import com.opencrm.common.event.dto.AssetSupersededEvent;
import com.opencrm.common.event.dto.AssetTerminatedEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.repository.SubscriptionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dropping the history projection and replaying the same events rebuilds the same history.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class AssetHistoryReplayIntegrationTest {
    @BeforeEach void authorizeRead() { AssetReadTestCaller.signIn(); }
    @AfterEach void clearReadAuthorization() { AssetReadTestCaller.clear(); }

    private static final String ASSET = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
    private static final String SUCCESSOR = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";
    private static final String ACCOUNT = "cust-replay";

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
    @Autowired AssetQueryController api;
    @Autowired JdbcTemplate jdbc;
    @Autowired SubscriptionRepository subscriptions;
    @Autowired AssetRepository assetRows;

    @Test
    void droppedProjectionReplaysToTheSameHistory() {
        seedVisibleAssets();
        applyAll();
        List<AssetHistoryEntryDto> first = api.history(ASSET).getData();
        SupersedeChainDto chain = api.supersedeChain(ASSET, "both").getData();
        assertThat(count("select count(*) from asset_history")).isEqualTo(4L);
        assertThat(first).extracting(entry -> entry.getEventType())
                .containsExactly("CREATED", "AMENDED", "SUPERSEDED", "TERMINATED");
        assertThat(chain.getSuccessors()).extracting(supersedeHop -> supersedeHop.getAssetId()).containsExactly(SUCCESSOR);

        projection.dropProjection();
        assertThat(count("select count(*) from asset_history")).isZero();

        applyAll();
        List<AssetHistoryEntryDto> second = api.history(ASSET).getData();
        assertThat(second).usingRecursiveComparison()
                .withComparatorForType((left, right) -> left.compareTo(right), BigDecimal.class)
                .isEqualTo(first);
        assertThat(api.supersedeChain(ASSET, "successors").getData().getSuccessors())
                .extracting(supersedeHop -> supersedeHop.getAssetId()).containsExactly(SUCCESSOR);
        assertThat(api.installedBase(ACCOUNT, LocalDate.parse("2026-01-01")).getData()).isEmpty();
        assertThat(api.installedBase(ACCOUNT, LocalDate.parse("2026-05-01")).getData())
                .extracting(asset -> asset.getAssetId()).containsExactly(ASSET);
        assertThat(api.installedBase(ACCOUNT, LocalDate.parse("2026-09-01")).getData()).isEmpty();
    }

    private void seedVisibleAssets() {
        Subscription subscription = subscriptions.saveAndFlush(Subscription.builder()
                .subscriptionNumber("SUB-replay")
                .customerId(ACCOUNT)
                .quoteId("Q-replay")
                .status(SubscriptionStatus.ACTIVE)
                .planName("Replay")
                .startDate(LocalDate.parse("2026-01-01"))
                .endDate(LocalDate.parse("2027-02-28"))
                .tenantId(UUID.fromString(AssetReadTestCaller.TENANT))
                .build());
        assetRows.saveAndFlush(asset(subscription.getId(), ASSET, "line-1"));
        assetRows.saveAndFlush(asset(subscription.getId(), SUCCESSOR, "line-2"));
    }

    private static Asset asset(Long subscriptionId, String uuid, String contractLineId) {
        return Asset.builder()
                .uuid(uuid)
                .accountId(ACCOUNT)
                .contractLineId(contractLineId)
                .subscriptionId(subscriptionId)
                .status(AssetStatus.ACTIVE)
                .effectiveStart(LocalDate.parse("2026-03-01"))
                .effectiveEnd(LocalDate.parse("2027-02-28"))
                .build();
    }

    private void applyAll() {
        projection.apply(new AssetCreatedEvent(
                ASSET, ACCOUNT, "line-1", 9L, null, "prod-1", new BigDecimal("2"),
                "ACTIVE", LocalDate.parse("2026-03-01"), LocalDate.parse("2027-02-28")), "evt-created");
        projection.apply(new AssetAmendedEvent(
                ASSET, ACCOUNT, null, null, null, null, new BigDecimal("5"), null,
                null, null, LocalDate.parse("2026-04-01"), "amd-1", "1"), "evt-amended");
        projection.apply(new AssetSupersededEvent(
                ASSET, ACCOUNT, SUCCESSOR, ASSET, null, LocalDate.parse("2026-07-01"),
                "amd-2", "2"), "evt-superseded");
        projection.apply(new AssetTerminatedEvent(
                ASSET, ACCOUNT, null, null, null, null, LocalDate.parse("2026-09-01"),
                "amd-3", "1"), "evt-terminated");
    }

    private long count(String sql) {
        Long count = jdbc.queryForObject(sql, Long.class);
        return count == null ? 0L : count;
    }
}
