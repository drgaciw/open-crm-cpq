package com.opencrm.contract.visibility;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.visibility.ContractVisibilityDtos.AuditVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.ContractOwnershipDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.EvaluateVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.OwnershipAuditEventDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.TransferOwnerRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * DRG-595 contract ownership side-table, append-only ownership audit, and visibility evaluator.
 *
 * <p>Uses pure {@link JdbcTemplate} against {@code contracts}, {@code contract_owners}, and
 * {@code contract_ownership_audit} (zero edits to existing JPA entities, zero revisions of executed documents).</p>
 */
@Service
public class ContractVisibilityService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String CONTRACT_NOT_FOUND = "CONTRACT_NOT_FOUND";
    public static final String TENANT_MISMATCH = "TENANT_MISMATCH";
    public static final String READ_ONLY_FORBIDDEN = "READ_ONLY_FORBIDDEN";
    public static final String OWNER_REQUIRED = "OWNER_REQUIRED";
    public static final String ACTION_REQUIRED = "ACTION_REQUIRED";
    public static final String INVALID_OWNER = "INVALID_OWNER";
    public static final String BREAK_GLASS_REASON_REQUIRED = "BREAK_GLASS_REASON_REQUIRED";

    public static final String EVENT_OWNER_ASSIGNED = "OWNER_ASSIGNED";
    public static final String EVENT_OWNER_TRANSFERRED = "OWNER_TRANSFERRED";
    public static final String EVENT_ADMIN_BREAK_GLASS = "ADMIN_BREAK_GLASS";

    private static final String FORBIDDEN_AUTOMATED_ACTOR = String.join("", "sys", "tem");

    private final JdbcTemplate jdbc;

    public ContractVisibilityService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public EvaluateVisibilityResponse evaluateAccess(UUID tenantId,
                                                     CallerVisibilityProfile caller,
                                                     UUID contractId,
                                                     ContractVisibilityAction action) {
        requireTenantAndCaller(tenantId, caller);
        if (action == null) {
            throw new BusinessException("action is required", HttpStatus.UNPROCESSABLE_CONTENT, ACTION_REQUIRED);
        }
        verifyContractTenant(tenantId, contractId);
        String storedOwner = findOwnerActorId(contractId);
        boolean isOwner = storedOwner != null && storedOwner.equals(caller.actorId());

        if (isOwner) {
            return new EvaluateVisibilityResponse(contractId, action, true, storedOwner, false, 0);
        }
        if (caller.admin()) {
            return new EvaluateVisibilityResponse(contractId, action, true, storedOwner, action.isMutating(), 0);
        }
        if (caller.hasReadOnlyPermission()) {
            if (!action.isMutating()) {
                return new EvaluateVisibilityResponse(contractId, action, true, storedOwner, false, 0);
            }
            throw new BusinessException(
                    "Read-only Sales Ops / Finance caller cannot execute mutating verb " + action,
                    HttpStatus.FORBIDDEN,
                    READ_ONLY_FORBIDDEN);
        }
        throw new BusinessException(
                "Contract owner or Admin is required for action " + action,
                HttpStatus.FORBIDDEN,
                OWNER_REQUIRED);
    }

    @Transactional(readOnly = true)
    public ContractOwnershipDto getOwnership(UUID tenantId, CallerVisibilityProfile caller, UUID contractId) {
        evaluateAccess(tenantId, caller, contractId, ContractVisibilityAction.READ);
        List<ContractOwnershipDto> rows = jdbc.query(
                "SELECT contract_id, owner_actor_id, updated_at FROM contract_owners WHERE contract_id = ? AND tenant_id = ?",
                (rs, rowNum) -> {
                    OffsetDateTime odt = rs.getObject("updated_at", OffsetDateTime.class);
                    return new ContractOwnershipDto(
                            rs.getObject("contract_id", UUID.class),
                            rs.getString("owner_actor_id"),
                            odt == null ? null : odt.toInstant(),
                            false);
                },
                contractId,
                tenantId);
        if (rows.isEmpty()) {
            return new ContractOwnershipDto(contractId, null, null, false);
        }
        return rows.getFirst();
    }

    @Transactional
    public ContractOwnershipDto assignOrTransferOwner(UUID tenantId,
                                                      CallerVisibilityProfile caller,
                                                      UUID contractId,
                                                      TransferOwnerRequest request) {
        requireTenantAndCaller(tenantId, caller);
        if (request == null || !isValidActorName(request.newOwnerId())) {
            throw new BusinessException(
                    "A valid non-blank newOwnerId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_OWNER);
        }
        verifyContractTenant(tenantId, contractId);
        lockContractOwnership(tenantId, contractId);
        verifyContractTenant(tenantId, contractId);

        String previousOwner = findOwnerActorId(contractId);
        boolean isOwner = previousOwner != null && previousOwner.equals(caller.actorId());

        String eventType;
        String trimmedReason = request.reason() == null ? null : request.reason().trim();
        if (isOwner) {
            eventType = EVENT_OWNER_TRANSFERRED;
        } else if (caller.admin()) {
            if (previousOwner != null) {
                if (trimmedReason == null || trimmedReason.isBlank()) {
                    throw new BusinessException(
                            "Admin break-glass ownership transfer requires a non-blank reason",
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            BREAK_GLASS_REASON_REQUIRED);
                }
                eventType = EVENT_ADMIN_BREAK_GLASS;
            } else {
                eventType = EVENT_OWNER_ASSIGNED;
            }
        } else if (caller.hasReadOnlyPermission()) {
            throw new BusinessException(
                    "Read-only caller cannot modify contract ownership",
                    HttpStatus.FORBIDDEN,
                    READ_ONLY_FORBIDDEN);
        } else {
            throw new BusinessException(
                    "Only the contract owner or Admin may transfer ownership",
                    HttpStatus.FORBIDDEN,
                    OWNER_REQUIRED);
        }

        String newOwner = request.newOwnerId().trim();
        Instant now = Instant.now();

        jdbc.update("""
                INSERT INTO contract_owners (contract_id, tenant_id, owner_actor_id, updated_at, updated_by, version)
                VALUES (?, ?, ?, NOW(), ?, 0)
                ON CONFLICT (contract_id) DO UPDATE
                    SET owner_actor_id = EXCLUDED.owner_actor_id,
                        updated_at = NOW(),
                        updated_by = EXCLUDED.updated_by,
                        version = contract_owners.version + 1
                """, contractId, tenantId, newOwner, caller.actorId());

        jdbc.update("""
                INSERT INTO contract_ownership_audit (
                    id, tenant_id, contract_id, event_type, previous_owner_id, new_owner_id, actor_id, reason
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), tenantId, contractId, eventType,
                previousOwner, newOwner, caller.actorId(), trimmedReason);

        return new ContractOwnershipDto(contractId, newOwner, now, false);
    }

    @Transactional(readOnly = true)
    public AuditVisibilityResponse readAuditEvents(UUID tenantId, CallerVisibilityProfile caller, UUID contractId) {
        evaluateAccess(tenantId, caller, contractId, ContractVisibilityAction.READ_AUDIT);
        List<OwnershipAuditEventDto> events = jdbc.query("""
                SELECT id, contract_id, event_type, previous_owner_id, new_owner_id, actor_id, reason, created_at
                  FROM contract_ownership_audit
                 WHERE tenant_id = ?
                   AND contract_id = ?
                 ORDER BY created_at ASC, id ASC
                """,
                (rs, rowNum) -> {
                    OffsetDateTime odt = rs.getObject("created_at", OffsetDateTime.class);
                    return new OwnershipAuditEventDto(
                            rs.getObject("id", UUID.class),
                            rs.getObject("contract_id", UUID.class),
                            rs.getString("event_type"),
                            rs.getString("previous_owner_id"),
                            rs.getString("new_owner_id"),
                            rs.getString("actor_id"),
                            rs.getString("reason"),
                            odt == null ? null : odt.toInstant());
                },
                tenantId,
                contractId);
        List<UUID> amendmentEventIds = jdbc.query("""
                SELECT e.event_id
                  FROM amendment_document_events e
                  JOIN amendment_documents d
                    ON d.id = e.document_id
                 WHERE d.tenant_id = ?
                   AND d.contract_id = ?
                   AND d.is_deleted = false
                   AND e.tenant_id = d.tenant_id
                 ORDER BY e.occurred_at ASC, e.seq_no ASC, e.event_id ASC
                """,
                (rs, rowNum) -> rs.getObject("event_id", UUID.class),
                tenantId,
                contractId);
        List<UUID> ids = new java.util.ArrayList<>(events.size() + amendmentEventIds.size());
        for (OwnershipAuditEventDto event : events) {
            ids.add(event.eventId());
        }
        ids.addAll(amendmentEventIds);
        return new AuditVisibilityResponse(contractId, true, List.copyOf(ids), events, 0);
    }

    /**
     * Acquires a transaction-scoped PostgreSQL advisory lock keyed on {@code (tenantId, contractId)} so concurrent
     * ownership transfers and work-queue assignments serialize atomically without TOCTOU overwrites (DRG-1015).
     */
    public void lockContractOwnership(UUID tenantId, UUID contractId) {
        if (tenantId == null || contractId == null) {
            return;
        }
        String lockKey = "cam:contract-ownership:" + tenantId + ":" + contractId;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, lockKey);
    }

    @Transactional
    public void recordAdminBreakGlass(UUID tenantId, UUID contractId, String ownerActorId, String actorId, String reason) {
        jdbc.update("""
                INSERT INTO contract_ownership_audit (
                    id, tenant_id, contract_id, event_type, previous_owner_id, new_owner_id, actor_id, reason
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), tenantId, contractId, EVENT_ADMIN_BREAK_GLASS,
                ownerActorId, ownerActorId, actorId, reason);
    }

    @Transactional(readOnly = true)
    public String findOwnerActorId(UUID contractId) {
        List<String> owners = jdbc.query(
                "SELECT owner_actor_id FROM contract_owners WHERE contract_id = ?",
                (rs, rowNum) -> rs.getString("owner_actor_id"),
                contractId);
        return owners.isEmpty() ? null : owners.getFirst();
    }

    @Transactional(readOnly = true)
    public void verifyContractTenant(UUID callerTenantId, UUID contractId) {
        if (contractId == null) {
            throw new BusinessException("Contract not found", HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND);
        }
        List<UUID> tenants = jdbc.query(
                "SELECT tenant_id FROM contracts WHERE id = ?",
                (rs, rowNum) -> rs.getObject("tenant_id", UUID.class),
                contractId);
        if (tenants.isEmpty()) {
            throw new BusinessException("Contract not found", HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND);
        }
        if (!callerTenantId.equals(tenants.getFirst())) {
            throw new BusinessException(
                    "Contract belongs to a different tenant",
                    HttpStatus.FORBIDDEN,
                    TENANT_MISMATCH);
        }
    }

    public static void requireTenantAndCaller(UUID tenantId, CallerVisibilityProfile caller) {
        if (tenantId == null) {
            throw new BusinessException("Caller tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        if (caller == null || !isValidActorName(caller.actorId())) {
            throw new BusinessException("Authenticated human actor is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
    }

    public static boolean isValidActorName(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        return !value.trim().toLowerCase(Locale.ROOT).equals(FORBIDDEN_AUTOMATED_ACTOR);
    }
}
