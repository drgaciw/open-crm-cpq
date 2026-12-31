package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record AmendmentView(
        UUID id,
        UUID contractId,
        String provisionalNumber,
        Integer amendmentSeq,
        String amendmentNumber,
        AmendmentDocumentStatus status,
        int version,
        String contentDigest,
        String approvalRef,
        String signatureEnvelopeRef,
        BigDecimal tcvDelta,
        BigDecimal arrDelta,
        BigDecimal oneTimeTotal,
        BigDecimal creditTotal,
        List<RevisionView> revisions,
        List<LineView> lines,
        UUID trueUpSnapshotId,
        String trueUpSnapshotContentHash) {

    public AmendmentView(
            UUID id,
            UUID contractId,
            String provisionalNumber,
            Integer amendmentSeq,
            String amendmentNumber,
            AmendmentDocumentStatus status,
            int version,
            String contentDigest,
            String approvalRef,
            String signatureEnvelopeRef,
            BigDecimal tcvDelta,
            BigDecimal arrDelta,
            BigDecimal oneTimeTotal,
            BigDecimal creditTotal,
            List<RevisionView> revisions,
            List<LineView> lines) {
        this(id, contractId, provisionalNumber, amendmentSeq, amendmentNumber, status, version,
                contentDigest, approvalRef, signatureEnvelopeRef, tcvDelta, arrDelta, oneTimeTotal, creditTotal,
                revisions, lines, null, null);
    }
}

