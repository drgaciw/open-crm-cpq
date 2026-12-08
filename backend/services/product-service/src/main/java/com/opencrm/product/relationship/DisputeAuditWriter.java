package com.opencrm.product.relationship;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Isolated writer for append-only {@link ProductRelationshipDisputeAudit} records.
 *
 * <p>{@link #recordRefusedResolution} executes in {@link Propagation#REQUIRES_NEW} so that a refused
 * non-Admin resolution attempt is durably persisted even when the caller's transaction rolls back
 * upon throwing HTTP 403 {@code DISPUTE_RESOLVE_FORBIDDEN} (DRG-599 / OQ-599-8).
 */
@Service
@RequiredArgsConstructor
public class DisputeAuditWriter {

    private final ProductRelationshipDisputeAuditRepository auditRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ProductRelationshipDisputeAudit recordRefusedResolution(String tenantId,
                                                                   Long relationshipId,
                                                                   Integer relationshipVersion,
                                                                   String actorId,
                                                                   String actorRoles,
                                                                   RelationshipDisputeStatus currentStatus,
                                                                   String attemptedNote) {
        String statusName = currentStatus != null ? currentStatus.name() : null;
        ProductRelationshipDisputeAudit entry = ProductRelationshipDisputeAudit.builder()
                .tenantId(tenantId)
                .relationshipId(relationshipId)
                .relationshipVersion(relationshipVersion)
                .eventType(DisputeAuditEventType.RESOLVE_REFUSED)
                .actorId(actorId)
                .actorRoles(actorRoles)
                .fromStatus(statusName)
                .toStatus(statusName)
                .reason(attemptedNote)
                .createdAt(Instant.now())
                .build();
        return auditRepository.saveAndFlush(entry);
    }

    public ProductRelationshipDisputeAudit appendInCurrentTransaction(String tenantId,
                                                                      Long relationshipId,
                                                                      Integer relationshipVersion,
                                                                      DisputeAuditEventType eventType,
                                                                      String actorId,
                                                                      String actorRoles,
                                                                      RelationshipDisputeStatus fromStatus,
                                                                      RelationshipDisputeStatus toStatus,
                                                                      String reason) {
        ProductRelationshipDisputeAudit entry = ProductRelationshipDisputeAudit.builder()
                .tenantId(tenantId)
                .relationshipId(relationshipId)
                .relationshipVersion(relationshipVersion)
                .eventType(eventType)
                .actorId(actorId)
                .actorRoles(actorRoles)
                .fromStatus(fromStatus != null ? fromStatus.name() : null)
                .toStatus(toStatus != null ? toStatus.name() : null)
                .reason(reason)
                .createdAt(Instant.now())
                .build();
        return auditRepository.save(entry);
    }
}
