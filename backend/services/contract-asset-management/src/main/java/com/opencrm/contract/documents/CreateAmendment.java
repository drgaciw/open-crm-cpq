package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record CreateAmendment(
        UUID lifecycleChangeId,
        int lifecycleChangeRevision,
        UUID targetQuoteId,
        String inputsSnapshotRef,
        SignaturePolicy signaturePolicy,
        LocalDate actionDate,
        LocalDate contractEffectiveDate,
        String backdatingReasonCode,
        String currency,
        List<LineCommand> lines,
        String intent,
        UUID trueUpSnapshotId,
        String trueUpSnapshotContentHash) {

    public CreateAmendment(
            UUID lifecycleChangeId,
            int lifecycleChangeRevision,
            UUID targetQuoteId,
            String inputsSnapshotRef,
            SignaturePolicy signaturePolicy,
            LocalDate actionDate,
            LocalDate contractEffectiveDate,
            String backdatingReasonCode,
            String currency,
            List<LineCommand> lines,
            String intent) {
        this(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, intent,
                null, null);
    }

    public CreateAmendment(
            UUID lifecycleChangeId,
            int lifecycleChangeRevision,
            UUID targetQuoteId,
            String inputsSnapshotRef,
            SignaturePolicy signaturePolicy,
            LocalDate actionDate,
            LocalDate contractEffectiveDate,
            String backdatingReasonCode,
            String currency,
            List<LineCommand> lines) {
        this(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, null);
    }

    public CreateAmendment withCurrency(String currency) {
        return new CreateAmendment(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, intent,
                trueUpSnapshotId, trueUpSnapshotContentHash);
    }

    public CreateAmendment withDates(LocalDate actionDate, LocalDate contractEffectiveDate, String backdatingReasonCode) {
        return new CreateAmendment(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, intent,
                trueUpSnapshotId, trueUpSnapshotContentHash);
    }

    public CreateAmendment withLifecycleChangeId(UUID lifecycleChangeId) {
        return new CreateAmendment(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, intent,
                trueUpSnapshotId, trueUpSnapshotContentHash);
    }

    public CreateAmendment withIntent(String intent) {
        return new CreateAmendment(lifecycleChangeId, lifecycleChangeRevision, targetQuoteId, inputsSnapshotRef,
                signaturePolicy, actionDate, contractEffectiveDate, backdatingReasonCode, currency, lines, intent,
                trueUpSnapshotId, trueUpSnapshotContentHash);
    }
}
