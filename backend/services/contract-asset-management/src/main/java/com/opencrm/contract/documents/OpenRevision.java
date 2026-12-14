package com.opencrm.contract.documents;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record OpenRevision(
        int version,
        UUID lifecycleChangeId,
        int lifecycleChangeRevision,
        UUID targetQuoteId,
        String inputsSnapshotRef,
        LocalDate actionDate,
        LocalDate contractEffectiveDate,
        String backdatingReasonCode,
        List<LineCommand> lines) {

    public OpenRevision withDates(LocalDate actionDate, LocalDate contractEffectiveDate, String backdatingReasonCode) {
        return new OpenRevision(version, lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                actionDate, contractEffectiveDate, backdatingReasonCode, lines);
    }
}

