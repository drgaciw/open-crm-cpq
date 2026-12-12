package com.opencrm.quote.continuation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Domain models for DRG-576 (Catalog A7.1: continuation line relationship decisions) and
 * DRG-599 (Catalog A7.2: whole-amendment MAPPING_CONTESTED hold &amp; immutable dispute workflow).
 */
public final class ContinuationRelationshipModels {

    private ContinuationRelationshipModels() {
    }

    public enum RelationshipType {
        SUCCESSOR,
        UPGRADE,
        ADD_ON,
        REPLACEMENT_RETIRED,
        NONE
    }

    public enum RelationshipDecisionType {
        ALLOWED_SAME_SKU,
        ALLOWED_SUCCESSOR,
        REJECTED
    }

    public enum MappingStatus {
        MAPPED,
        CONTESTED,
        RESOLVED
    }

    public enum DisputeHistoryEventType {
        DISPUTED,
        RESOLVED,
        REVALIDATED_AND_REPRICED,
        APPLICATION_BLOCKED,
        APPLIED
    }

    public record RelationshipEdge(
            String sourceSku,
            String targetSku,
            RelationshipType relationshipType,
            String relationshipVersion,
            boolean active) {
    }

    /**
     * DRG-576 A7.1 persisted line-level relationship decision carrying
     * {@code {sourceSku, targetSku, lifecycleIntent, relationshipVersion, decision, decidedAt}}.
     */
    public record ContinuationRelationshipDecision(
            UUID id,
            String tenantId,
            String continuationId,
            int lineNumber,
            String sourceSku,
            String targetSku,
            String lifecycleIntent,
            RelationshipType relationshipType,
            String relationshipVersion,
            RelationshipDecisionType decision,
            String reasonCode,
            Instant decidedAt) {
    }

    public record PreviewLineMappingInput(
            int lineNumber,
            String sourceSku,
            String proposedTargetSku,
            String mappingVersion) {
    }

    public record AmendmentLineMapping(
            UUID id,
            String tenantId,
            String amendmentId,
            int lineNumber,
            String sourceSku,
            String proposedTargetSku,
            String resolvedTargetSku,
            String mappingVersion,
            MappingStatus status,
            String disputedBy,
            String disputeReason,
            String resolvedBy,
            String resolutionReason,
            boolean revalidatedAfterResolution,
            boolean repricedAfterResolution,
            boolean approvalsRefreshedAfterResolution,
            Instant updatedAt) {

        public String effectiveTargetSku() {
            return resolvedTargetSku != null ? resolvedTargetSku : proposedTargetSku;
        }
    }

    /** Append-only immutable dispute audit history record (DRG-599 A7.2). */
    public record DisputeHistoryRecord(
            UUID id,
            String tenantId,
            String amendmentId,
            int lineNumber,
            DisputeHistoryEventType eventType,
            String actorId,
            String actorRole,
            String mappingVersion,
            String previousTargetSku,
            String targetSku,
            String reason,
            Instant occurredAt) {
    }

    public record RevalidationRefreshResult(
            String amendmentId,
            int totalLines,
            boolean revalidated,
            boolean repriced,
            boolean approvalsRefreshed,
            BigDecimal repricedTotalNet,
            Instant refreshedAt) {
    }

    public record AmendmentApplyResult(
            String amendmentId,
            boolean applied,
            int appliedLineCount,
            int totalLineCount,
            List<Integer> appliedLineNumbers,
            String holdCode,
            List<Integer> contestedLineNumbers,
            BigDecimal repricedTotalNet,
            boolean approvalsRefreshed) {
    }

    public record EvaluateRelationshipCommand(
            String continuationId,
            int lineNumber,
            String sourceSku,
            String targetSku,
            String lifecycleIntent,
            boolean entitlementValid,
            List<RelationshipEdge> availableRelationships) {
    }

    public record DisputeMappingCommand(
            String actorRole,
            String reason) {
    }

    public record ResolveDisputeCommand(
            String actorRole,
            String newTargetSku,
            String newMappingVersion,
            String resolutionReason) {
    }
}
