package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetCreatedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

/**
 * Churn counts an asset's exit once and nothing after it. The amend-after-supersede half is already
 * pinned by {@link AssetReportServiceTest#amendmentAfterSupersedeIsNotADownsize()}.
 */
class AssetTerminalStateChurnTest {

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
    void c1RepeatedTerminationIsChurnOnce() {
        terminated("evt-t1", "2026-03-01");
        terminated("evt-t2", "2026-03-10");
        assertRecorded("CREATED", "TERMINATED", "TERMINATED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.TERMINATED);

        AssetChurnReport report = marchChurn();

        assertSoftly(softly -> {
            softly.assertThat(report.getEvents()).extracting(event -> event.getEffectiveDate())
                    .containsExactly(LocalDate.parse("2026-03-01"));
            softly.assertThat(report.getQuantityChurned()).isEqualByComparingTo("10");
        });
    }

    @Test
    void c2DownsizeAfterTerminateIsIgnoredAndQuantityReconciles() {
        terminated("evt-t", "2026-03-01");
        amendedToFour("2026-03-15");
        assertRecorded("CREATED", "TERMINATED", "AMENDED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.AMENDED);

        AssetChurnReport report = marchChurn();
        BigDecimal opening = installedQuantity("2026-02-28");
        BigDecimal closing = installedQuantity("2026-03-31");

        assertSoftly(softly -> {
            softly.assertThat(report.getEvents()).extracting(event -> event.getChurnKind())
                    .containsExactly(AssetChurnKind.TERMINATED);
            softly.assertThat(opening.subtract(report.getQuantityChurned()))
                    .as("opening quantity less churn equals closing quantity").isEqualByComparingTo(closing);
        });
    }

    @Test
    void c3DownsizeAfterATerminationBeforeThePeriodIsIgnored() {
        terminated("evt-t", "2026-02-10");
        amendedToFour("2026-03-15");
        assertRecorded("CREATED", "TERMINATED", "AMENDED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.AMENDED);

        assertThat(marchChurn().getEvents()).isEmpty();
    }

    @Test
    void c4RepeatOfATerminationBeforeThePeriodIsIgnored() {
        terminated("evt-t1", "2026-02-10");
        terminated("evt-t2", "2026-03-10");
        assertRecorded("CREATED", "TERMINATED", "TERMINATED");
        assertRefusedByCanonicalRule(AssetStatus.TERMINATED, AssetStatus.TERMINATED);

        assertThat(marchChurn().getEvents()).isEmpty();
    }

    @Test
    void g3TerminationOnALaterDateThanTheSupersedeIsNotChurn() {
        superseded("2026-03-01");
        terminated("evt-t", "2026-03-15");
        assertRecorded("CREATED", "SUPERSEDED", "TERMINATED");

        assertThat(marchChurn().getEvents()).isEmpty();
    }

    private void assertRefusedByCanonicalRule(AssetStatus from, AssetStatus to) {
        assertThat(transitions.allowed(from, to)).as("%s -> %s", from, to).isFalse();
    }

    private void assertRecorded(String... kinds) {
        assertThat(projection.history(ASSET)).extracting(entry -> entry.getEventType()).containsExactly(kinds);
    }

    private AssetChurnReport marchChurn() {
        return reports.churn(ACCOUNT, LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-31"));
    }

    private BigDecimal installedQuantity(String date) {
        return projection.installedBase(ACCOUNT, LocalDate.parse(date)).stream()
                .map(asset -> asset.getQuantity()).reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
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
