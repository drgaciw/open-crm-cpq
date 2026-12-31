package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence.PinnedReading;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@DisplayName("DRG-570 snapshot window coverage")
class TrueUpSnapshotEvidenceLoaderCoverageTest {

    private static final Instant START = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void partialWindowIsIncompleteEvenWhenReadingsStayInsideBounds() {
        TrueUpSnapshotEvidence partial = evidence(List.of(reading(
                Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-15T00:00:00Z"))));
        assertThat(TrueUpSnapshotEvidenceLoader.readingsInsideWindow(partial)).isTrue();
        assertThat(TrueUpSnapshotEvidenceLoader.coversMeasurementWindow(partial)).isFalse();
    }

    @Test
    void contiguousReadingsCoverTheDeclaredWindow() {
        TrueUpSnapshotEvidence complete = evidence(List.of(
                reading(START, Instant.parse("2026-11-16T00:00:00Z")),
                reading(Instant.parse("2026-11-16T00:00:00Z"), END)));
        assertThat(TrueUpSnapshotEvidenceLoader.coversMeasurementWindow(complete)).isTrue();
    }

    private static TrueUpSnapshotEvidence evidence(List<PinnedReading> readings) {
        return new TrueUpSnapshotEvidence(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "SUB", "CORE",
                START, END, TrueUpSnapshotStatus.FROZEN, "a".repeat(64), false, readings);
    }

    private static PinnedReading reading(Instant start, Instant end) {
        return new PinnedReading(
                UUID.randomUUID(), BigDecimal.TEN, MeterReadingStatus.ATTESTED, "b".repeat(64),
                start, end, false, null, MeterReadingStatus.ATTESTED);
    }
}
