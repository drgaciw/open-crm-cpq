package com.opencrm.contract.documents.dryrun;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityCheckResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityRemedy;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * DRG-551 read-only reversibility check service (OQ6 / OQ5 Option A).
 *
 * <p>Classifies an existing {@link AmendmentDocument} in the caller's tenant into
 * {@link ReversibilityRemedy#REMEDY_NEW_REVISION} (pre-EXECUTED),
 * {@link ReversibilityRemedy#REMEDY_CORRECTING_AMENDMENT} (post-EXECUTED / applied; never VOID,
 * delete, or rate-period rewrite), or {@link ReversibilityRemedy#TERMINAL_NOT_REVERSIBLE}
 * ({@code WITHDRAWN} / {@code VOID}).</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LifecycleReversibleCheckService {

    private final AmendmentDocumentRepository documents;

    public ReversibilityCheckResponse checkReversibility(UUID tenantId, UUID documentId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (documentId == null) {
            throw new BusinessException("documentId is required", HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT_ID");
        }

        AmendmentDocument doc = documents.findById(documentId)
                .filter(d -> !d.isDeleted() && tenantId.equals(d.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentDocument", documentId.toString()));

        AmendmentDocumentStatus status = doc.getStatus();
        return switch (status) {
            case DRAFT, IN_REVIEW, APPROVED, OUT_FOR_SIGNATURE, REJECTED -> new ReversibilityCheckResponse(
                    doc.getId(),
                    doc.getContractId(),
                    status,
                    doc.getCurrentRevisionNo(),
                    ReversibilityRemedy.REMEDY_NEW_REVISION,
                    true,
                    false,
                    false,
                    false,
                    "Pre-EXECUTED document may be modified via a new commercial revision (OQ6).");
            case EXECUTED, APPLIED, PARTIALLY_APPLIED, APPLY_BLOCKED -> new ReversibilityCheckResponse(
                    doc.getId(),
                    doc.getContractId(),
                    status,
                    doc.getCurrentRevisionNo(),
                    ReversibilityRemedy.REMEDY_CORRECTING_AMENDMENT,
                    false,
                    false,
                    false,
                    false,
                    "Executed or applied document is immutable; issue a new correcting amendment (OQ5 Option A; no VOID, delete, or rate-period rewrite).");
            case WITHDRAWN, VOID -> new ReversibilityCheckResponse(
                    doc.getId(),
                    doc.getContractId(),
                    status,
                    doc.getCurrentRevisionNo(),
                    ReversibilityRemedy.TERMINAL_NOT_REVERSIBLE,
                    false,
                    false,
                    false,
                    false,
                    "Terminal document cannot be reversed or reopened.");
        };
    }
}
