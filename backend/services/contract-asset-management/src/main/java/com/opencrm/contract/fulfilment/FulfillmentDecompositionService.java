package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentRequest;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.FulfillmentRequestView;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.PlannedFulfillmentOperation;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DRG-578 CAM single-writer durable fulfilment decomposition service.
 *
 * <p>Decomposes commercial units keyed on {@code (LicenseModel, ActionCode)} and persists
 * idempotent rows into {@code fulfilment_requests} keyed on {@code (tenant_id, document_id,
 * unit_no, operation)}. Never dispatches ERP sync or calls order-service.
 */
@Service
@RequiredArgsConstructor
public class FulfillmentDecompositionService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private final AmendmentDocumentRepository documents;
    private final FulfillmentRequestRepository requests;
    private final FulfillmentDecompositionEngine engine;

    @Transactional
    public DecomposeFulfillmentResponse decomposeAndPersist(UUID tenantId,
                                                            String principalId,
                                                            DecomposeFulfillmentRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        if (principalId == null || principalId.isBlank()) {
            throw new BusinessException("Verified caller identity is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        if (request == null || request.documentId() == null) {
            throw new BusinessException("documentId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, FulfillmentDecompositionEngine.INVALID_DECOMPOSITION_UNIT);
        }

        AmendmentDocument doc = requireTenantDocument(tenantId, request.documentId());
        List<PlannedFulfillmentOperation> planned = engine.decompose(request.units());

        List<FulfillmentRequestView> persisted = new ArrayList<>();
        List<PlannedFulfillmentOperation> noOps = new ArrayList<>();
        int blockedCount = 0;

        for (PlannedFulfillmentOperation op : planned) {
            if (op.noOp()) {
                noOps.add(op);
                continue;
            }
            FulfillmentRequest saved = requests
                    .findByTenantIdAndDocumentIdAndUnitNoAndOperation(tenantId, doc.getId(), op.unitNo(), op.operation())
                    .orElseGet(() -> requests.saveAndFlush(FulfillmentRequest.builder()
                            .id(UUID.randomUUID())
                            .tenantId(tenantId)
                            .documentId(doc.getId())
                            .unitNo(op.unitNo())
                            .operation(op.operation())
                            .licenseModel(op.licenseModel())
                            .actionCode(op.actionCode())
                            .compensatable(op.compensatable())
                            .status(op.status())
                            .dependencyOrder(op.dependencyOrder())
                            .notBefore(op.notBefore())
                            .requiresReplacementEvidence(op.requiresReplacementEvidence())
                            .blockingReason(op.blockingReason())
                            .createdAt(Instant.now())
                            .createdBy(principalId.trim())
                            .build()));
            if (saved.getStatus() == FulfillmentRequestStatus.BLOCKED) {
                blockedCount++;
            }
            persisted.add(FulfillmentRequestView.from(saved));
        }

        return new DecomposeFulfillmentResponse(
                doc.getId(),
                List.copyOf(persisted),
                List.copyOf(noOps),
                blockedCount,
                false,
                false);
    }

    @Transactional(readOnly = true)
    public List<FulfillmentRequestView> listByDocument(UUID tenantId, UUID documentId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        if (documentId == null) {
            throw new BusinessException("documentId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, FulfillmentDecompositionEngine.INVALID_DECOMPOSITION_UNIT);
        }
        requireTenantDocument(tenantId, documentId);
        return requests.findByTenantIdAndDocumentIdOrderByDependencyOrderAscUnitNoAsc(tenantId, documentId)
                .stream()
                .map(FulfillmentRequestView::from)
                .toList();
    }

    private AmendmentDocument requireTenantDocument(UUID tenantId, UUID documentId) {
        return documents.findById(documentId)
                .filter(doc -> !doc.isDeleted() && tenantId.equals(doc.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentDocument", documentId.toString()));
    }
}
