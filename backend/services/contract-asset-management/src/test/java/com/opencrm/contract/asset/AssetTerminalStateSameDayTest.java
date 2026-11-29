package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetCreatedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Same-day rows around a terminal exit. OQ-656-3 still governs the source of same-day order. */
class AssetTerminalStateSameDayTest {

    private static final String ACCOUNT = "cust-656";
    private static final String ASSET = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
    private static final String SUCCESSOR = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";
    private static final String EXIT_DAY = "2026-04-01";

    private final AssetLifecycleTransitions transitions = new AssetLifecycleTransitions();
    private AssetHistoryProjection projection;
    private AssetReportService reports;

    @BeforeEach
    void setUp() {
        AssetReadTestCaller.signIn();
        InMemoryAssetHistoryStore store = new InMemoryAssetHistoryStore();
        projection = new AssetHistoryProjection(store);
        reports = new AssetReportService(projection, store);
        created(ASSET, "2026-01-01", "2026-06-20");
    }

    @AfterEach
    void clearAuthorization() {
        AssetReadTestCaller.clear();
    }

    @Test
    void p3SameDayAmendAfterTerminateIsIgnored() {
        terminated("evt-t", EXIT_DAY);
        amendedToFour(EXIT_DAY);
        assertAmendIsAfterExit("TERMINATED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.AMENDED);

        assertThat(installedOn(EXIT_DAY)).isEmpty();
    }

    @Test
    void p4SameDayAmendAfterSupersedeIsIgnored() {
        created(SUCCESSOR, EXIT_DAY, "2026-12-31");
        superseded(EXIT_DAY);
        amendedToFour(EXIT_DAY);
        assertAmendIsAfterExit("SUPERSEDED");
        assertRefusedByCanonicalRule(AssetStatus.SUPERSEDED, AssetStatus.AMENDED);

        assertThat(installedOn(EXIT_DAY)).containsExactly(SUCCESSOR);
    }

    @Test
    void c5SameDayDownsizeAfterSupersedeIsIgnored() {
        superseded(EXIT_DAY);
        amendedToFour(EXIT_DAY);
        assertAmendIsAfterExit("SUPERSEDED");
        assertRefusedByCanonicalRule(AssetStatus.SUPERSEDED, AssetStatus.AMENDED);

        assertThat(aprilChurn().getEvents()).isEmpty();
    }

    /** Pair of C5; also pinned by {@link AssetReportServiceTest#sameDayDownsizeStillCountsWhenTheAssetIsAlsoSuperseded()}. */
    @Test
    void g2SameDayDownsizeBeforeSupersedeStillCounts() {
        amendedToFour(EXIT_DAY);
        superseded(EXIT_DAY);
        assertThat(positionOf("AMENDED")).isLessThan(positionOf("SUPERSEDED"));

        assertThat(aprilChurn().getEvents()).singleElement().satisfies(event -> {
            assertThat(event.getChurnKind()).isEqualTo(AssetChurnKind.DOWNSIZED);
            assertThat(event.getQuantityChurned()).isEqualByComparingTo("6");
        });
    }

    private void assertRefusedByCanonicalRule(AssetStatus from, AssetStatus to) {
        assertThat(transitions.allowed(from, to)).as("%s -> %s", from, to).isFalse();
    }

    private void assertAmendIsAfterExit(String exit) {
        assertThat(positionOf("AMENDED")).isGreaterThan(positionOf(exit));
    }

    private int positionOf(String kind) {
        List<String> kinds = projection.history(ASSET).stream().map(AssetHistoryEntryDto::getEventType).toList();
        assertThat(kinds).containsOnlyOnce(kind);
        return kinds.indexOf(kind);
    }

    private AssetChurnReport aprilChurn() {
        return reports.churn(ACCOUNT, LocalDate.parse("2026-04-01"), LocalDate.parse("2026-04-30"));
    }

    private List<String> installedOn(String date) {
        return projection.installedBase(ACCOUNT, LocalDate.parse(date)).stream()
                .map(InstalledAssetDto::getAssetId).toList();
    }

    private void created(String assetId, String start, String end) {
        projection.apply(new AssetCreatedEvent(assetId, ACCOUNT, "line-1", 1L, null, "prod-1",
                new BigDecimal("10"), "ACTIVE", LocalDate.parse(start), LocalDate.parse(end)), "evt-" + assetId);
    }

    private void amendedToFour(String date) {
        AssetReportTestEvents.amended(projection, "evt-amended", ASSET, ACCOUNT, LocalDate.parse(date),
                "amd-a", "1", new BigDecimal("4"));
    }

    private void superseded(String date) {
        AssetReportTestEvents.superseded(projection, "evt-superseded", ASSET, ACCOUNT, LocalDate.parse(date),
                "amd-s", "1", SUCCESSOR);
    }

    private void terminated(String eventId, String date) {
        AssetReportTestEvents.terminated(projection, eventId, ASSET, ACCOUNT, LocalDate.parse(date),
                "amd-" + eventId, "1");
    }
}
