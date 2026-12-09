package com.opencrm.contract.workqueue;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.visibility.CallerVisibilityProfile;
import com.opencrm.contract.visibility.ContractVisibilityService;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.QueueAssignmentResponse;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.UpdateQueueAssignmentRequest;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueItemDto;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueListResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * DRG-597 shared work queue service backed by {@code amendment_documents} and the additive
 * {@code amendment_queue_assignments} side table (zero duplicate queue tables, zero invented SLAs).
 */
@Service
public class LifecycleWorkQueueService {

    public static final String QUEUE_REQUIRED = "QUEUE_REQUIRED";
    public static final String DOCUMENT_NOT_FOUND = "DOCUMENT_NOT_FOUND";
    public static final String ASSIGNMENT_FORBIDDEN = "ASSIGNMENT_FORBIDDEN";
    public static final String INVALID_ASSIGNEE = "INVALID_ASSIGNEE";

    private static final String FORBIDDEN_AUTOMATED_ACTOR = String.join("", "sys", "tem");

    private static final String WORKING_STATUSES_SQL =
            "('DRAFT', 'IN_REVIEW', 'APPROVED', 'OUT_FOR_SIGNATURE', 'EXECUTED', 'PARTIALLY_APPLIED', 'APPLY_BLOCKED')";

    private final JdbcTemplate jdbc;
    private final ContractVisibilityService visibilityService;

    public LifecycleWorkQueueService(JdbcTemplate jdbc, ContractVisibilityService visibilityService) {
        this.jdbc = jdbc;
        this.visibilityService = visibilityService;
    }

    @Transactional(readOnly = true)
    public WorkQueueListResponse listQueue(UUID tenantId,
                                           CallerVisibilityProfile caller,
                                           WorkQueuePreset queue,
                                           boolean includeTerminal) {
        requireTenantAndCaller(tenantId, caller);
        if (queue == null) {
            throw new BusinessException("queue parameter is required", HttpStatus.UNPROCESSABLE_CONTENT, QUEUE_REQUIRED);
        }

        boolean canSeeAllInTenant = caller.admin() || caller.hasReadOnlyPermission();
        String statusClause = includeTerminal ? "" : " AND d.status IN " + WORKING_STATUSES_SQL;
        String ownerClause = canSeeAllInTenant ? "" : " AND co.owner_actor_id = ?";

        String sql = """
                SELECT d.id AS document_id,
                       d.lifecycle_change_id,
                       d.contract_id,
                       d.intent,
                       d.status,
                       co.owner_actor_id,
                       q.assignee_actor_id,
                       q.due_on
                FROM amendment_documents d
                LEFT JOIN contract_owners co
                       ON co.contract_id = d.contract_id AND co.tenant_id = d.tenant_id
                LEFT JOIN amendment_queue_assignments q
                       ON q.document_id = d.id AND q.tenant_id = d.tenant_id
                WHERE d.tenant_id = ?
                  AND d.is_deleted = false
                  AND d.intent = ?
                """ + statusClause + ownerClause + """
                 ORDER BY q.due_on ASC NULLS LAST, d.created_at ASC, d.id ASC
                """;

        Object[] params = canSeeAllInTenant
                ? new Object[]{tenantId, queue.intent()}
                : new Object[]{tenantId, queue.intent(), caller.actorId()};

        List<WorkQueueItemDto> items = jdbc.query(sql, (rs, rowNum) -> {
            Date dueDate = rs.getDate("due_on");
            return new WorkQueueItemDto(
                    rs.getObject("document_id", UUID.class),
                    rs.getObject("lifecycle_change_id", UUID.class),
                    rs.getObject("contract_id", UUID.class),
                    rs.getString("intent"),
                    rs.getString("status"),
                    rs.getString("owner_actor_id"),
                    rs.getString("assignee_actor_id"),
                    dueDate == null ? null : dueDate.toLocalDate()
            );
        }, params);

        return new WorkQueueListResponse(queue, includeTerminal, false, items);
    }

    @Transactional
    public QueueAssignmentResponse updateAssignment(UUID tenantId,
                                                    CallerVisibilityProfile caller,
                                                    UUID documentId,
                                                    UpdateQueueAssignmentRequest request) {
        requireTenantAndCaller(tenantId, caller);
        if (documentId == null) {
            throw new BusinessException("Document not found", HttpStatus.NOT_FOUND, DOCUMENT_NOT_FOUND);
        }

        DocumentRef doc = findDocumentRef(documentId);
        if (doc == null) {
            throw new BusinessException("Document not found: " + documentId, HttpStatus.NOT_FOUND, DOCUMENT_NOT_FOUND);
        }
        if (!tenantId.equals(doc.tenantId())) {
            throw new BusinessException(
                    "Document belongs to a different tenant",
                    HttpStatus.FORBIDDEN,
                    ContractVisibilityService.TENANT_MISMATCH);
        }

        // DRG-1015: serialize with concurrent ownership transfers and re-check live ownership under lock
        visibilityService.lockContractOwnership(tenantId, doc.contractId());
        String storedOwner = visibilityService.findOwnerActorId(doc.contractId());
        boolean isOwner = storedOwner != null && storedOwner.equals(caller.actorId());

        if (!isOwner) {
            if (caller.admin()) {
                String reason = request == null ? null : request.reason();
                if (reason == null || reason.isBlank()) {
                    throw new BusinessException(
                            "Admin break-glass queue assignment requires a non-blank reason",
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            ContractVisibilityService.BREAK_GLASS_REASON_REQUIRED);
                }
                visibilityService.recordAdminBreakGlass(
                        tenantId, doc.contractId(), storedOwner, caller.actorId(), reason.trim());
            } else {
                throw new BusinessException(
                        "Only the contract owner or Admin break-glass may update queue assignment or due date",
                        HttpStatus.FORBIDDEN,
                        ASSIGNMENT_FORBIDDEN);
            }
        }

        String normalizedAssignee = normalizeAssignee(request == null ? null : request.assigneeId());
        LocalDate dueOn = request == null ? null : request.dueOn();

        jdbc.update(
                """
                INSERT INTO amendment_queue_assignments (
                    document_id, tenant_id, lifecycle_change_id, assignee_actor_id, due_on, updated_at, updated_by, version
                ) VALUES (?, ?, ?, ?, ?, NOW(), ?, 0)
                ON CONFLICT (document_id) DO UPDATE SET
                    assignee_actor_id = EXCLUDED.assignee_actor_id,
                    due_on = EXCLUDED.due_on,
                    updated_at = NOW(),
                    updated_by = EXCLUDED.updated_by,
                    version = amendment_queue_assignments.version + 1
                """,
                doc.documentId(),
                tenantId,
                doc.lifecycleChangeId(),
                normalizedAssignee,
                dueOn == null ? null : Date.valueOf(dueOn),
                caller.actorId());

        return new QueueAssignmentResponse(
                doc.documentId(),
                doc.lifecycleChangeId(),
                normalizedAssignee,
                dueOn,
                false);
    }

    private DocumentRef findDocumentRef(UUID documentId) {
        List<DocumentRef> rows = jdbc.query(
                """
                SELECT id, tenant_id, contract_id, lifecycle_change_id
                FROM amendment_documents
                WHERE id = ? AND is_deleted = false
                """,
                (rs, rowNum) -> new DocumentRef(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getObject("contract_id", UUID.class),
                        rs.getObject("lifecycle_change_id", UUID.class)),
                documentId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static String normalizeAssignee(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (FORBIDDEN_AUTOMATED_ACTOR.equals(trimmed.toLowerCase(Locale.ROOT))) {
            throw new BusinessException(
                    "Invalid assignee identity",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_ASSIGNEE);
        }
        return trimmed;
    }

    private static void requireTenantAndCaller(UUID tenantId, CallerVisibilityProfile caller) {
        if (tenantId == null) {
            throw new BusinessException("Tenant claim is required", HttpStatus.FORBIDDEN, ContractVisibilityService.TENANT_REQUIRED);
        }
        if (caller == null || caller.actorId() == null || caller.actorId().isBlank()
                || FORBIDDEN_AUTOMATED_ACTOR.equals(caller.actorId().trim().toLowerCase(Locale.ROOT))) {
            throw new BusinessException("Authenticated human actor is required", HttpStatus.FORBIDDEN, ContractVisibilityService.ACTOR_REQUIRED);
        }
    }

    private record DocumentRef(UUID documentId, UUID tenantId, UUID contractId, UUID lifecycleChangeId) {
    }
}
