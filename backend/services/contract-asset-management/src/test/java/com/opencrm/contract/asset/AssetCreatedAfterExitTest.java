package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetCreatedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Characterization only (DRG-939). Records what the asset reads do today when an asset is created
 * again after it was terminated or superseded. Whether it should be reinstalled, stay out, or be
 * refused when written is undecided. These tests do not settle that rule; change them when it is decided.
 */
class AssetCreatedAfterExitTest {

    private static final String ACCOUNT = "cust-939";
    private static final String ASSET = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
    private static final String SUCCESSOR = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";

    private AssetHistoryProjection projection;
    private AssetReportService reports;

    @BeforeEach
    void setUp() {
        AssetReadTestCaller.signIn();
        InMemoryAssetHistoryStore store = new InMemoryAssetHistoryStore();
        projection = new AssetHistoryProjection(store);
        reports = new AssetReportService(projection, store);
        created("evt-created", "2026-01-01", "10");
    }

    @AfterEach
    void clearAuthorization() {
        AssetReadTestCaller.clear();
    }

    @Test
    void createdAfterTerminationCurrentlyStaysOutOfTheInstalledBase() {
        terminated("evt-t1", "2026-03-01");
        created("evt-again", "2026-04-01", "6");

        assertRecorded("CREATED", "TERMINATED", "CREATED");
        assertInstalledOnlyBefore("2026-02-28", "2026-04-01");
    }

    @Test
    void createdAfterSupersedeCurrentlyStaysOutOfTheInstalledBase() {
        superseded("2026-03-01");
        created("evt-again", "2026-04-01", "6");

        assertRecorded("CREATED", "SUPERSEDED", "CREATED");
        assertInstalledOnlyBefore("2026-02-28", "2026-04-01");
    }

    @Test
    void createdAfterTerminationIsCurrentlyAbsentFromUpcomingRenewals() {
        terminated("evt-t1", "2026-03-01");
        created("evt-again", "2026-04-01", "6");

        assertThat(reports.upcomingRenewals(ACCOUNT, LocalDate.parse("2026-12-01"),
                LocalDate.parse("2026-12-31"), null, null).getAssets()).isEmpty();
    }

    @Test
    void secondTerminationAfterCreatedAgainIsCurrentlyNotChurn() {
        terminated("evt-t1", "2026-03-01");
        created("evt-again", "2026-04-01", "6");
        terminated("evt-t2", "2026-05-01");

        assertRecorded("CREATED", "TERMINATED", "CREATED", "TERMINATED");
        AssetChurnReport report = reports.churn(ACCOUNT, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"));
        assertThat(report.getEvents()).extracting(AssetChurnEventDto::getEffectiveDate)
                .containsExactly(LocalDate.parse("2026-03-01"));
        assertThat(report.getQuantityChurned()).isEqualByComparingTo("10");
    }

    private void assertInstalledOnlyBefore(String beforeExit, String createdAgain) {
        assertThat(projection.installedBase(ACCOUNT, LocalDate.parse(beforeExit)))
                .extracting(InstalledAssetDto::getAssetId).containsExactly(ASSET);
        assertThat(projection.installedBase(ACCOUNT, LocalDate.parse(createdAgain))).isEmpty();
    }

    private void assertRecorded(String... kinds) {
        assertThat(projection.history(ASSET)).extracting(AssetHistoryEntryDto::getEventType).containsExactly(kinds);
    }

    private void created(String eventId, String start, String quantity) {
        projection.apply(new AssetCreatedEvent(ASSET, ACCOUNT, "line-1", 1L, null, "prod-1",
                new BigDecimal(quantity), "ACTIVE", LocalDate.parse(start), LocalDate.parse("2026-12-31")), eventId);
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
