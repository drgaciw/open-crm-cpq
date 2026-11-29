package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetCreatedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** As-of and renewal reads ignore an amendment dated after the asset left the installed base. */
class AssetTerminalStateProjectionTest {

    private static final String ACCOUNT = "cust-656";
    private static final String ASSET = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
    private static final String SUCCESSOR = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";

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
    void p1AmendAfterTerminateIsIgnored() {
        terminated("evt-t", "2026-03-01");
        amendedToFour("2026-03-15");
        assertRecorded("CREATED", "TERMINATED", "AMENDED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.AMENDED);

        assertThat(installedOn("2026-03-31")).isEmpty();
    }

    @Test
    void p2AmendAfterSupersedeIsIgnored() {
        created(SUCCESSOR, "2026-04-01", "2026-12-31");
        superseded("2026-04-01");
        amendedToFour("2026-04-15");
        assertRecorded("CREATED", "SUPERSEDED", "AMENDED");
        assertRefusedByCanonicalRule(AssetStatus.SUPERSEDED, AssetStatus.AMENDED);

        assertThat(installedOn("2026-04-30")).containsExactly(SUCCESSOR);
    }

    @Test
    void r1AmendAfterTerminateIsNotAnUpcomingRenewal() {
        terminated("evt-t", "2026-03-01");
        amendedToFour("2026-03-15");
        assertRecorded("CREATED", "TERMINATED", "AMENDED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.AMENDED);

        assertThat(reports.upcomingRenewals(ACCOUNT, LocalDate.parse("2026-06-01"), LocalDate.parse("2026-06-30"),
                null, null).getAssets()).isEmpty();
    }

    @Test
    void g1HistoryStillListsTheAmendmentAfterTheExit() {
        terminated("evt-t", "2026-03-01");
        amendedToFour("2026-03-15");

        assertRecorded("CREATED", "TERMINATED", "AMENDED");
    }

    @Test
    void repeatedTerminationKeepsTheAssetOut() {
        terminated("evt-t1", "2026-03-01");
        terminated("evt-t2", "2026-03-10");
        assertRecorded("CREATED", "TERMINATED", "TERMINATED");

        assertThat(installedOn("2026-03-01")).isEmpty();
        assertThat(installedOn("2026-03-31")).isEmpty();
    }

    @Test
    void terminationAfterSupersedeKeepsThePredecessorOut() {
        created(SUCCESSOR, "2026-04-01", "2026-12-31");
        superseded("2026-04-01");
        terminated("evt-t", "2026-04-15");
        assertRecorded("CREATED", "SUPERSEDED", "TERMINATED");

        assertThat(installedOn("2026-04-30")).containsExactly(SUCCESSOR);
    }

    private void assertRefusedByCanonicalRule(AssetStatus from, AssetStatus to) {
        assertThat(transitions.allowed(from, to)).as("%s -> %s", from, to).isFalse();
    }

    private void assertRecorded(String... kinds) {
        assertThat(projection.history(ASSET)).extracting(AssetHistoryEntryDto::getEventType).containsExactly(kinds);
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
