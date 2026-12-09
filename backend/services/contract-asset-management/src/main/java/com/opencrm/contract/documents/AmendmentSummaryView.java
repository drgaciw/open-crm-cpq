package com.opencrm.contract.documents;

import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.SignaturePolicy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Summary projection returned by {@code GET /api/v1/contracts/{contractId}/amendments}.
 */
public record AmendmentSummaryView(
        UUID id,
        UUID contractId,
        String provisionalNumber,
        Integer amendmentSeq,
        String amendmentNumber,
        DocumentKind documentKind,
        AmendmentDocumentStatus status,
        SignaturePolicy signaturePolicy,
        LocalDate actionDate,
        LocalDate contractEffectiveDate,
        int version,
        String currency,
        BigDecimal tcvDelta,
        BigDecimal arrDelta) {
}
