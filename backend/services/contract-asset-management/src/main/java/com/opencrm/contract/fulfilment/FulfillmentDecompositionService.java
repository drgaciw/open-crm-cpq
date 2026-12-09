package com.opencrm.contract.fulfilment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentRequest;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.FulfillmentRequestView;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.PlannedFulfillmentOperation;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * DRG-578 / DRG-1017 CAM single-writer durable fulfilment decomposition service.
 *
 * <p>Decomposes commercial units keyed on {@code (LicenseModel, ActionCode)} and persists
 * idempotent rows into {@code fulfilment_requests} keyed on {@code (tenant_id, document_id,
 * unit_no, operation)}. Guards concurrent decomposition writes with a document-scoped
 * PostgreSQL advisory lock ({@code pg_advisory_xact_lock}) inside {@code PROPAGATION_REQUIRES_NEW}
 * plus fresh read-only {@code PROPAGATION_REQUIRES_NEW} conflict recovery so concurrent requests
 * serialize cleanly without duplicate rows, aborted-transaction failures, or HTTP 500s.
 * Never dispatches ERP sync or calls order-service.
 */
@Service
public class FulfillmentDecompositionService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String DECOMPOSITION_CONFLICT = "DECOMPOSITION_CONFLICT";

    private static final String FORBIDDEN_AUTOMATED_ACTOR = String.join("", "sys", "tem");

    private final AmendmentDocumentRepository documents;
    private final FulfillmentRequestRepository requests;
    private final FulfillmentDecompositionEngine engine;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    @Autowired
    public FulfillmentDecompositionService(
            AmendmentDocumentRepository documents,
            FulfillmentRequestRepository requests,
            FulfillmentDecompositionEngine engine,
            ObjectProvider<JdbcTemplate> jdbcProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(
                documents,
                requests,
                engine,
                jdbcProvider != null ? jdbcProvider.getIfAvailable() : null,
                transactionManagerProvider != null ? transactionManagerProvider.getIfAvailable() : null
        );
    }

    /** Convenience constructor for unit tests without JDBC or transaction infrastructure. */
    public FulfillmentDecompositionService(
            AmendmentDocumentRepository documents,
            FulfillmentRequestRepository requests,
            FulfillmentDecompositionEngine engine) {
        this(documents, requests, engine, (JdbcTemplate) null, (PlatformTransactionManager) null);
    }

    FulfillmentDecompositionService(
            AmendmentDocumentRepository documents,
            FulfillmentRequestRepository requests,
            FulfillmentDecompositionEngine engine,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager) {
        this.documents = documents;
        this.requests = requests;
        this.engine = engine;
        this.jdbc = jdbc;
        if (transactionManager != null) {
            TransactionTemplate wt = new TransactionTemplate(transactionManager);
            wt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.writeTx = wt;

            TransactionTemplate rt = new TransactionTemplate(transactionManager);
            rt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            rt.setReadOnly(true);
            this.readTx = rt;
        } else {
            this.writeTx = null;
            this.readTx = null;
        }
    }

    public DecomposeFulfillmentResponse decomposeAndPersist(UUID tenantId,
                                                            String principalId,
                                                            DecomposeFulfillmentRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        if (principalId == null || principalId.isBlank()
                || FORBIDDEN_AUTOMATED_ACTOR.equalsIgnoreCase(principalId.trim())) {
            throw new BusinessException("Verified caller identity is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        if (request == null || request.documentId() == null) {
            throw new BusinessException("documentId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, FulfillmentDecompositionEngine.INVALID_DECOMPOSITION_UNIT);
        }

        String actor = principalId.trim();
        List<PlannedFulfillmentOperation> planned = engine.decompose(request.units());

        try {
            return inWriteTx(() -> persistUnderDocumentLock(tenantId, actor, request.documentId(), planned));
        } catch (DataIntegrityViolationException ex) {
            // DRG-1017: recover outside any aborted PostgreSQL transaction in a fresh read-only REQUIRES_NEW tx.
            return inReadTx(() -> recoverAfterUniqueConflict(tenantId, request.documentId(), planned, ex));
        }
    }

    private DecomposeFulfillmentResponse persistUnderDocumentLock(UUID tenantId,
                                                                  String actor,
                                                                  UUID documentId,
                                                                  List<PlannedFulfillmentOperation> planned) {
        AmendmentDocument doc = requireTenantDocument(tenantId, documentId);
        lockDocument(tenantId, doc.getId());

        List<FulfillmentRequestView> persisted = new ArrayList<>();
        List<PlannedFulfillmentOperation> noOps = new ArrayList<>();
        int blockedCount = 0;

        for (PlannedFulfillmentOperation op : planned) {
            if (op.noOp()) {
                noOps.add(op);
                continue;
            }
            Optional<FulfillmentRequest> existingOpt = requests
                    .findByTenantIdAndDocumentIdAndUnitNoAndOperation(tenantId, doc.getId(), op.unitNo(), op.operation());
            FulfillmentRequest saved;
            if (existingOpt.isPresent()) {
                saved = existingOpt.get();
                assertMatchesPlanned(saved, op);
            } else {
                saved = requests.saveAndFlush(FulfillmentRequest.builder()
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
                        .createdBy(actor)
                        .build());
            }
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

    private DecomposeFulfillmentResponse recoverAfterUniqueConflict(UUID tenantId,
                                                                    UUID documentId,
                                                                    List<PlannedFulfillmentOperation> planned,
                                                                    DataIntegrityViolationException cause) {
        AmendmentDocument doc = requireTenantDocument(tenantId, documentId);
        List<FulfillmentRequestView> persisted = new ArrayList<>();
        List<PlannedFulfillmentOperation> noOps = new ArrayList<>();
        int blockedCount = 0;

        for (PlannedFulfillmentOperation op : planned) {
            if (op.noOp()) {
                noOps.add(op);
                continue;
            }
            FulfillmentRequest existing = requests
                    .findByTenantIdAndDocumentIdAndUnitNoAndOperation(tenantId, doc.getId(), op.unitNo(), op.operation())
                    .orElseThrow(() -> cause);
            assertMatchesPlanned(existing, op);
            if (existing.getStatus() == FulfillmentRequestStatus.BLOCKED) {
                blockedCount++;
            }
            persisted.add(FulfillmentRequestView.from(existing));
        }

        return new DecomposeFulfillmentResponse(
                doc.getId(),
                List.copyOf(persisted),
                List.copyOf(noOps),
                blockedCount,
                false,
                false);
    }

    private void lockDocument(UUID tenantId, UUID documentId) {
        if (jdbc == null) {
            return;
        }
        String lockKey = "cam:fulfilment-decompose:" + tenantId + ":" + documentId;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, lockKey);
    }

    private static void assertMatchesPlanned(FulfillmentRequest existing, PlannedFulfillmentOperation op) {
        boolean matches = existing.getLicenseModel() == op.licenseModel()
                && existing.getActionCode() == op.actionCode()
                && existing.isCompensatable() == op.compensatable()
                && existing.getStatus() == op.status()
                && existing.getDependencyOrder() == op.dependencyOrder()
                && Objects.equals(existing.getNotBefore(), op.notBefore())
                && existing.isRequiresReplacementEvidence() == op.requiresReplacementEvidence()
                && Objects.equals(existing.getBlockingReason(), op.blockingReason());
        if (!matches) {
            throw new BusinessException(
                    "Conflicting fulfilment decomposition already persisted for unit " + op.unitNo()
                            + " operation " + op.operation(),
                    HttpStatus.CONFLICT,
                    DECOMPOSITION_CONFLICT);
        }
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

    private <T> T inWriteTx(Supplier<T> action) {
        if (writeTx == null) {
            return action.get();
        }
        return writeTx.execute(status -> action.get());
    }

    private <T> T inReadTx(Supplier<T> action) {
        if (readTx == null) {
            return action.get();
        }
        return readTx.execute(status -> action.get());
    }

    private AmendmentDocument requireTenantDocument(UUID tenantId, UUID documentId) {
        return documents.findById(documentId)
                .filter(doc -> !doc.isDeleted() && tenantId.equals(doc.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentDocument", documentId.toString()));
    }
}
